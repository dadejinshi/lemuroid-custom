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

#ifndef LIBRETRODROID_AUDIO_H
#define LIBRETRODROID_AUDIO_H

#include <array>
#include <atomic>
#include <cstdint>
#include <unistd.h>
#include <oboe/Oboe.h>
#include <oboe/FifoBuffer.h>

#include "resamplers/linearresampler.h"

namespace libretrodroid {

class Audio: public oboe::AudioStreamDataCallback, oboe::AudioStreamErrorCallback {
private:
    struct AudioLatencySettings {
        unsigned bufferSizeInVideoFrames;
        bool useLowLatencyStream;
    };

    const AudioLatencySettings DEFAULT_LATENCY_SETTINGS { 8, false };
    const AudioLatencySettings LOW_LATENCY_SETTINGS { 4, true };

public:
    Audio(int32_t sampleRate, double refreshRate, bool preferLowLatencyAudio);
    ~Audio() override = default;

    void start();
    void stop();

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream *oboeStream,
        void *audioData,
        int32_t numFrames
    ) override;

    void onErrorAfterClose(oboe::AudioStream *oldStream, oboe::Result result) override;

public:
    void write(const int16_t *data, size_t frames);
    void setPlaybackSpeed(const double newPlaybackSpeed);

    // Tells the audio thread the current video frame speed. Audio is decoupled from
    // it: samples are always consumed in real time so the pitch never changes, while
    // the extra samples produced while fast forwarding are dropped (oldest first)
    // once the backlog grows past kMaxBacklogSeconds. Calling this with a value
    // going back to 1 clears the remaining backlog so no stale audio is replayed.
    void setFrameSpeed(unsigned int speed);

private:
    static int32_t roundToEven(int32_t x);
    double computeDynamicBufferConversionFactor(double dt);
    int32_t computeAudioBufferSize();
    bool initializeStream();
    std::unique_ptr<Audio::AudioLatencySettings> findBestLatencySettings(bool preferLowLatencyAudio);
    double computeMaximumLatency() const;

    // These must only be called from the audio callback thread, since they advance
    // the read counter of the FIFO.
    void maintainBacklog();
    void discardOldestFrames(uint32_t frames);
    uint32_t backlogThresholdFrames() const;
    uint32_t backlogFloorFrames() const;

private:
    const double kp = 0.006;
    const double ki = 0.00002;
    const double maxp = 0.003;
    const double maxi = 0.02;

    // Maximum backlog kept while fast forwarding. The task budget suggests
    // 400~500ms, so we use 450ms. It is additionally capped to 90% of the FIFO
    // capacity so the drop always triggers before the FIFO can overflow.
    const double kMaxBacklogSeconds = 0.45;
    // Samples kept (the freshest ones) after dropping the backlog. It bridges the
    // gap between two retro_run() calls so trimming never causes an underrun.
    const double kBacklogFloorSeconds = 0.05;
    // The FIFO is allocated with at least this much room so the threshold above is
    // reachable and high frame speeds cannot overflow it.
    const double kFifoCapacitySeconds = 1.0;

    // Above this frame speed the trimmed backlog turns into a rapid sequence of
    // jumps (at 8x a seam every ~64ms). Measured with tools/audio_ff_sim.py, the
    // crossfade below removes the resulting clicks at every speed, so the audio stays
    // audible while fast forwarding.
    const unsigned int kMaxAudibleFastForwardSpeed = 4;

    // Crossfade applied right after a backlog trim, in samples. ~4ms at 32.8kHz.
    const int32_t kSeamRampFrames = 144;

    LinearResampler resampler;
    std::unique_ptr<oboe::FifoBuffer> fifoBuffer = nullptr;
    std::unique_ptr<int16_t[]> temporaryAudioBuffer = nullptr;

    oboe::ManagedStream stream = nullptr;
    std::unique_ptr<oboe::LatencyTuner> latencyTuner = nullptr;

    bool startRequested = false;
    int32_t inputSampleRate;
    double contentRefreshRate = 60.0;

    double baseConversionFactor = 1.0;

    double framesToSubmit = 0.0;
    double errorIntegral = 0.0;

    double playbackSpeed = 1.0;

    // Capacity the PI controller targets (the original, latency oriented size).
    // The FIFO itself may be larger to make room for the fast forward backlog.
    uint32_t normalCapacityFrames = 0;

    // Written by any thread, read by the audio callback thread.
    std::atomic<unsigned int> frameSpeed { 1 };
    std::atomic<bool> backlogClearRequested { false };
    // Set by the audio thread when a trim introduced a waveform discontinuity, so the
    // next chunk is crossfaded in instead of starting with a hard step (declick).
    std::atomic<bool> seamPending { false };
    // Last stereo sample handed to the output, used as the start point of the seam
    // crossfade. Only touched from the audio callback thread.
    int16_t lastOutputSample[2] { 0, 0 };

    std::unique_ptr<AudioLatencySettings> audioLatencySettings;
};

} // namespace libretrodroid

#endif //LIBRETRODROID_AUDIO_H
