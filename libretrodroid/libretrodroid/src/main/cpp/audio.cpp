/*
 *     Copyright (C) 2019  Filippo Scognamiglio
 *
 *     This program is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     This program is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

#include "log.h"

#include "audio.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>

namespace libretrodroid {

Audio::Audio(int32_t sampleRate, double refreshRate, bool preferLowLatencyAudio) {
    LOGI("Audio initialization has been called with input sample rate %d", sampleRate);

    contentRefreshRate = refreshRate;
    inputSampleRate = sampleRate;
    audioLatencySettings = findBestLatencySettings(preferLowLatencyAudio);
    initializeStream();
}

bool Audio::initializeStream() {
    LOGI("Using low latency stream: %d", audioLatencySettings->useLowLatencyStream);

    int32_t audioBufferSize = computeAudioBufferSize();

    oboe::AudioStreamBuilder builder;
    builder.setChannelCount(2);
    builder.setDirection(oboe::Direction::Output);
    builder.setFormat(oboe::AudioFormat::I16);
    builder.setDataCallback(this);
    builder.setErrorCallback(this);

    if (audioLatencySettings->useLowLatencyStream) {
        builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
    } else {
        builder.setFramesPerCallback(audioBufferSize / 10);
    }

    oboe::Result result = builder.openManagedStream(stream);
    if (result == oboe::Result::OK) {
        baseConversionFactor = (double) inputSampleRate / stream->getSampleRate();

        // This is the size the PI controller regulates against: it defines the
        // regular playback latency (the buffer settles around half of it).
        normalCapacityFrames = (uint32_t) std::max(audioBufferSize, 1);

        // The FIFO gets extra room so that, while fast forwarding, the backlog can
        // grow up to kMaxBacklogSeconds before we start dropping the oldest samples.
        // Without it the FIFO would silently overflow and chop the stream into
        // tiny fragments.
        uint32_t fifoCapacityFrames = std::max<uint32_t>(
            normalCapacityFrames,
            (uint32_t) std::ceil(kFifoCapacitySeconds * (double) inputSampleRate)
        );

        fifoBuffer = std::make_unique<oboe::FifoBuffer>(2, fifoCapacityFrames);
        temporaryAudioBuffer = std::unique_ptr<int16_t[]>(
            new int16_t[fifoCapacityFrames * 2]
        );
        latencyTuner = std::make_unique<oboe::LatencyTuner>(*stream);
        return true;
    } else {
        LOGE("Failed to create stream. Error: %s", oboe::convertToText(result));
        stream = nullptr;
        latencyTuner = nullptr;
        return false;
    }
}

std::unique_ptr<Audio::AudioLatencySettings> Audio::findBestLatencySettings(bool preferLowLatencyAudio) {
    if (oboe::AudioStreamBuilder::isAAudioRecommended() && preferLowLatencyAudio) {
        return std::make_unique<AudioLatencySettings>(LOW_LATENCY_SETTINGS);
    } else {
        return std::make_unique<AudioLatencySettings>(DEFAULT_LATENCY_SETTINGS);
    }
}

int32_t Audio::computeAudioBufferSize() {
    double maxLatency = computeMaximumLatency();
    LOGI("Average audio latency set to: %f ms", maxLatency * 0.5);
    double sampleRateDivisor = 500.0 / maxLatency;
    return roundToEven(inputSampleRate / sampleRateDivisor);
}

double Audio::computeMaximumLatency() const {
    double maxLatency = (audioLatencySettings->bufferSizeInVideoFrames / contentRefreshRate) * 1000;
    return std::max(maxLatency, 32.0);
}

void Audio::start() {
    startRequested = true;
    if (stream != nullptr)
        stream->requestStart();
}

void Audio::stop() {
    startRequested = false;
    if (stream != nullptr)
        stream->requestStop();
}

void Audio::write(const int16_t *data, size_t frames) {
    fifoBuffer->write(data, frames * 2);
}

void Audio::setPlaybackSpeed(const double newPlaybackSpeed) {
    playbackSpeed = newPlaybackSpeed;
}

void Audio::setFrameSpeed(unsigned int speed) {
    unsigned int previousSpeed = frameSpeed.exchange(speed, std::memory_order_acq_rel);

    // Leaving fast forward: the samples still sitting in the FIFO are stale (their
    // content is way behind the current game time), so the audio thread is asked to
    // drop them and resume from the freshest audio.
    if (previousSpeed > 1 && speed <= 1) {
        backlogClearRequested.store(true, std::memory_order_release);
        LOGD("Audio backlog clear requested (frame speed %u -> %u)", previousSpeed, speed);
    }
}

void Audio::maintainBacklog() {
    if (fifoBuffer == nullptr) return;

    if (backlogClearRequested.exchange(false, std::memory_order_acq_rel)) {
        uint32_t available = fifoBuffer->getFullFramesAvailable();
        uint32_t keep = backlogFloorFrames();
        if (available > keep) {
            uint32_t dropped = available - keep;
            discardOldestFrames(dropped);
            LOGD("Cleared audio backlog on fast forward exit: dropped %u frames", dropped);
        }
        // The controller integrated a bogus error while the buffer was overflowing.
        // Restart from zero so the consumption rate does not drift afterwards.
        errorIntegral = 0.0;
    }

    if (frameSpeed.load(std::memory_order_relaxed) > 1) {
        uint32_t available = fifoBuffer->getFullFramesAvailable();
        uint32_t threshold = backlogThresholdFrames();
        if (available > threshold) {
            uint32_t keep = backlogFloorFrames();
            uint32_t dropped = available - keep;
            discardOldestFrames(dropped);
            errorIntegral = 0.0;
            LOGD(
                "Trimming fast forward backlog: dropped %u frames (available %u, threshold %u)",
                dropped, available, threshold
            );
        }
    }
}

void Audio::discardOldestFrames(uint32_t frames) {
    if (frames == 0 || fifoBuffer == nullptr) return;

    uint32_t available = fifoBuffer->getFullFramesAvailable();
    uint32_t toDiscard = std::min(frames, available);
    if (toDiscard == 0) return;

    // Only the audio callback thread advances the read counter (reads happen here,
    // writes happen on the emulation thread), so jumping it forward drops the oldest
    // samples without racing the producer.
    fifoBuffer->setReadCounter(fifoBuffer->getReadCounter() + toDiscard);

    // The jump leaves a discontinuity in the output stream: ask for a fade in.
    seamPending.store(true, std::memory_order_relaxed);
}

uint32_t Audio::backlogThresholdFrames() const {
    uint32_t capacity = fifoBuffer->getBufferCapacityInFrames();
    uint32_t byTime = (uint32_t) std::llround(kMaxBacklogSeconds * (double) inputSampleRate);
    uint32_t byCapacity = (uint32_t) ((double) capacity * 0.9);
    return std::max(std::min(byTime, byCapacity), 1u);
}

uint32_t Audio::backlogFloorFrames() const {
    uint32_t threshold = backlogThresholdFrames();
    uint32_t byTime = (uint32_t) std::llround(kBacklogFloorSeconds * (double) inputSampleRate);
    // Always keep less than the threshold so a trim can always make progress.
    return std::max(std::min(byTime, threshold / 2), 1u);
}

oboe::DataCallbackResult Audio::onAudioReady(oboe::AudioStream *oboeStream, void *audioData, int32_t numFrames) {
    maintainBacklog();

    // While fast forwarding the buffer level cannot be regulated (samples are
    // produced faster than real time), so the PI controller is bypassed. This keeps
    // the consumption exactly at 1x: sample content advances at real time and the
    // pitch stays untouched.
    bool fastForwarding = frameSpeed.load(std::memory_order_relaxed) > 1;
    double dynamicBufferFactor = fastForwarding
        ? 1.0
        : computeDynamicBufferConversionFactor(0.001 * numFrames);
    double finalConversionFactor = baseConversionFactor * dynamicBufferFactor * playbackSpeed;

    // When using low-latency stream, numFrames is very low (~100) and the dynamic buffer scaling doesn't work with rounding.
    // By keeping track of the "fractional" frames we can keep the error smaller.
    framesToSubmit += numFrames * finalConversionFactor;
    int32_t currentFramesToSubmit = std::round(framesToSubmit);
    framesToSubmit -= currentFramesToSubmit;

    // Defensive bound: never read (nor zero-fill) past the scratch buffer.
    currentFramesToSubmit = std::min<int32_t>(
        currentFramesToSubmit,
        (int32_t) fifoBuffer->getBufferCapacityInFrames()
    );

    if (currentFramesToSubmit <= 0) {
        // Nothing to consume (can happen right after a backlog clear, before the
        // emulation thread writes new samples). Submit silence instead of feeding
        // the resampler with an empty input.
        memset(audioData, 0, sizeof(int16_t) * 2 * (size_t) numFrames);
        lastOutputSample[0] = 0;
        lastOutputSample[1] = 0;
        latencyTuner->tune();
        return oboe::DataCallbackResult::Continue;
    }

    fifoBuffer->readNow(temporaryAudioBuffer.get(), currentFramesToSubmit * 2);

    auto outputArray = reinterpret_cast<int16_t *>(audioData);
    resampler.resample(temporaryAudioBuffer.get(), currentFramesToSubmit, outputArray, numFrames);

    // Declick: a trim jumps the read cursor, so this chunk is not continuous with the
    // previous one. Instead of restarting from zero (which is itself a step from the
    // last emitted sample), blend from that last sample into the new content over a few
    // milliseconds. Measured with tools/audio_ff_sim.py this removes the clicks that
    // made fast forward sound distorted, at 2x/4x/8x alike.
    if (seamPending.exchange(false, std::memory_order_acq_rel)) {
        int32_t rampFrames = std::min<int32_t>(numFrames, kSeamRampFrames);
        for (int32_t frame = 0; frame < rampFrames; ++frame) {
            double gain = (double) frame / (double) rampFrames;
            double fadeOut = 1.0 - gain;
            for (int channel = 0; channel < 2; ++channel) {
                double blended =
                    lastOutputSample[channel] * fadeOut + outputArray[frame * 2 + channel] * gain;
                double clamped = std::max(-32768.0, std::min(32767.0, blended));
                outputArray[frame * 2 + channel] = (int16_t) std::lround(clamped);
            }
        }
    }

    if (numFrames > 0) {
        lastOutputSample[0] = outputArray[(numFrames - 1) * 2];
        lastOutputSample[1] = outputArray[(numFrames - 1) * 2 + 1];
    }

    latencyTuner->tune();

    return oboe::DataCallbackResult::Continue;
}

// To prevent audio buffer overruns or underruns we set up a PI controller. The idea is to run the
// audio slower when the buffer is empty and faster when it's full.
double Audio::computeDynamicBufferConversionFactor(double dt) {
    // Regulate against the "normal" capacity (the original, latency oriented size)
    // instead of the actual FIFO size, which is larger to hold the fast forward
    // backlog. Otherwise a bigger FIFO would move the target latency.
    double framesCapacityInBuffer = normalCapacityFrames > 0
        ? (double) normalCapacityFrames
        : (double) fifoBuffer->getBufferCapacityInFrames();
    double framesAvailableInBuffer = fifoBuffer->getFullFramesAvailable();

    // Error is represented by normalized distance to half buffer utilization. Range [-1.0, 1.0]
    double errorMeasure = (framesCapacityInBuffer - 2.0f * framesAvailableInBuffer) / framesCapacityInBuffer;

    errorIntegral += errorMeasure * dt;

    // Wikipedia states that human ear resolution is around 3.6 Hz within the octave of 1000–2000 Hz.
    // This changes continuously, so we should try to keep it a very low value.
    double proportionalAdjustment = std::clamp(kp * errorMeasure, -maxp, maxp);

    // Ki is a lot lower, so it's safe if it exceeds the ear threshold. Hopefully convergence will
    // be slow enough to be not perceptible. We need to battle test this value.
    double integralAdjustment = std::clamp(ki * errorIntegral, -maxi, maxi);

    double finalAdjustment = proportionalAdjustment + integralAdjustment;

    LOGD("Audio speed adjustments (p: %f) (i: %f)", proportionalAdjustment, integralAdjustment);

    return 1.0 - (finalAdjustment);
}

int32_t Audio::roundToEven(int32_t x) {
    return (x / 2) * 2;
}

void Audio::onErrorAfterClose(oboe::AudioStream* oldStream, oboe::Result result) {
    AudioStreamErrorCallback::onErrorAfterClose(oldStream, result);
    LOGI("Stream error in oboe::onErrorAfterClose %s", oboe::convertToText(result));

    if (result != oboe::Result::ErrorDisconnected)
        return;

    initializeStream();
    if (startRequested) {
        start();
    }
}

} //namespace libretrodroid
