#!/usr/bin/env python3
"""
Host-side model of LibretroDroid's fast-forward audio path.

It mirrors the code in
  LibretroDroid/libretrodroid/src/main/cpp/audio.cpp
so the seam (click) behaviour can be measured without a device:

  * production runs at `speed` x real time (each retro_run emits one video frame of
    samples, and `step()` calls retro_run `speed` times per real frame)
  * consumption always runs at 1x (pitch stays correct)
  * the surplus is trimmed by maintainBacklog(): drop the oldest frames, keep
    kBacklogFloorSeconds worth of the freshest ones
  * optional declick: a short fade-in applied to the first chunk after a trim

Metrics:
  * seams per second              (how choppy the audio is)
  * peak step between two samples (the click that is heard as distortion)
  * clicks per second             (steps above a threshold, 10% of full scale)

Run: python3 audio_ff_sim.py
"""

import math

SAMPLE_RATE = 32768          # mGBA GBA core sample rate
VIDEO_FPS = 60.0
FRAMES_PER_VIDEO_FRAME = SAMPLE_RATE / VIDEO_FPS
CALLBACK_PERIOD_S = 0.010    # oboe callback cadence, ~10ms
CALLBACK_FRAMES = int(round(SAMPLE_RATE * CALLBACK_PERIOD_S))

K_MAX_BACKLOG_SECONDS = 0.45
K_BACKLOG_FLOOR_SECONDS = 0.05
K_FIFO_CAPACITY_SECONDS = 1.0
K_SEAM_RAMP_FRAMES = 144

FIFO_CAPACITY = int(SAMPLE_RATE * K_FIFO_CAPACITY_SECONDS)
THRESHOLD = min(int(K_MAX_BACKLOG_SECONDS * SAMPLE_RATE), int(FIFO_CAPACITY * 0.9))
FLOOR = min(int(K_BACKLOG_FLOOR_SECONDS * SAMPLE_RATE), THRESHOLD // 2)

CLICK_STEP_THRESHOLD = 0.10 * 32767  # 10% of full scale


def music(i):
    """Stand-in for game music: a few continuous sines plus a slow vibrato.

    Continuous phase matters: a real GBA tune is a smooth waveform, so any jump in
    the sample stream is audible as a click.
    """
    t = i / SAMPLE_RATE
    v = 1.0 + 0.002 * math.sin(2 * math.pi * 5 * t)
    s = (math.sin(2 * math.pi * 220 * t * v) * 0.4
         + math.sin(2 * math.pi * 330 * t * v) * 0.3
         + math.sin(2 * math.pi * 660 * t * v) * 0.2)
    return s * 0.6


def simulate(speed, declick, seconds=3.0, capacity_seconds=K_FIFO_CAPACITY_SECONDS):
    capacity = int(SAMPLE_RATE * capacity_seconds)
    threshold = min(int(K_MAX_BACKLOG_SECONDS * SAMPLE_RATE), int(capacity * 0.9))
    floor = min(int(K_BACKLOG_FLOOR_SECONDS * SAMPLE_RATE), threshold // 2)

    produced = 0                      # frames appended to the FIFO
    read_pos = 0                      # FIFO read cursor
    out_prev = None
    seams = 0
    clicks = 0
    peak_step = 0.0
    total_out = 0
    seam_pending = False
    emitted = []                      # keep the stream to inspect at the end

    total_callbacks = int(seconds / CALLBACK_PERIOD_S)
    for cb in range(total_callbacks):
        # ---- production: `speed` retro_run calls per real video frame --------------
        elapsed = (cb + 1) * CALLBACK_PERIOD_S
        target = int(elapsed * SAMPLE_RATE * speed)
        produced = target

        available = produced - read_pos

        # ---- maintainBacklog(): trim when too much is queued ----------------------
        if speed > 1 and available > threshold:
            dropped = available - floor
            read_pos += dropped
            available = produced - read_pos
            seams += 1
            seam_pending = True

        # ---- consumption at exactly 1x --------------------------------------------
        want = CALLBACK_FRAMES
        if want > available:
            want = available
        chunk = []
        for k in range(want):
            idx = read_pos
            sample = int(max(-32768, min(32767, music(idx) * 32767)))
            read_pos += 1
            chunk.append(sample)

        if want < CALLBACK_FRAMES:
            chunk.extend([0] * (CALLBACK_FRAMES - want))

        # ---- declick: fade in right after a trim ----------------------------------
        if declick and seam_pending:
            ramp = min(len(chunk), K_SEAM_RAMP_FRAMES)
            for i in range(ramp):
                chunk[i] = int(chunk[i] * (i / ramp))
            seam_pending = False
        elif seam_pending:
            seam_pending = False

        # ---- metrics --------------------------------------------------------------
        for s in chunk:
            if out_prev is not None:
                step = abs(s - out_prev)
                peak_step = max(peak_step, step)
                if step > CLICK_STEP_THRESHOLD:
                    clicks += 1
            out_prev = s
            total_out += 1
        emitted.extend(chunk)

    return {
        "speed": speed,
        "declick": declick,
        "seams": seams,
        "seams_per_s": seams / seconds,
        "peak_step": peak_step,
        "peak_step_pct": 100.0 * peak_step / 32767,
        "clicks": clicks,
        "clicks_per_s": clicks / seconds,
    }


def simulate_dual_path(speed, seconds=3.0):
    """Reference: BGM rendered on its own 1x path (what the patched core does)."""
    read_pos = 0
    out_prev = None
    peak_step = 0.0
    clicks = 0
    for _ in range(int(seconds / CALLBACK_PERIOD_S)):
        chunk = []
        for _k in range(CALLBACK_FRAMES):
            chunk.append(int(max(-32768, min(32767, music(read_pos) * 32767))))
            read_pos += 1
        for s in chunk:
            if out_prev is not None:
                step = abs(s - out_prev)
                peak_step = max(peak_step, step)
                if step > CLICK_STEP_THRESHOLD:
                    clicks += 1
            out_prev = s
    return {
        "speed": speed,
        "declick": True,
        "seams": 0,
        "seams_per_s": 0.0,
        "peak_step": peak_step,
        "peak_step_pct": 100.0 * peak_step / 32767,
        "clicks": clicks,
        "clicks_per_s": clicks / seconds,
        "note": "dual path (BGM rendered at 1x separately)",
    }


def main():
    print(f"sample rate      : {SAMPLE_RATE} Hz")
    print(f"callback         : {CALLBACK_PERIOD_S*1000:.0f} ms / {CALLBACK_FRAMES} frames")
    print(f"fifo capacity    : {FIFO_CAPACITY} frames ({K_FIFO_CAPACITY_SECONDS:.2f}s)")
    print(f"trim threshold   : {THRESHOLD} frames ({THRESHOLD/SAMPLE_RATE*1000:.0f} ms)")
    print(f"trim floor       : {FLOOR} frames ({FLOOR/SAMPLE_RATE*1000:.0f} ms)")
    print(f"click threshold  : step > {CLICK_STEP_THRESHOLD:.0f} (10% FS)")
    print()

    header = f"{'speed':>5} {'mode':<22} {'seams/s':>8} {'peak step':>10} {'clicks/s':>9}"
    print(header)
    print("-" * len(header))
    for speed in (2, 4, 8):
        for declick in (False, True):
            r = simulate(speed, declick)
            mode = "single path + declick" if declick else "single path (raw)"
            print(f"{speed:>4}x {mode:<22} {r['seams_per_s']:>8.2f} "
                  f"{r['peak_step_pct']:>9.1f}% {r['clicks_per_s']:>9.2f}")
    for speed in (2, 4, 8):
        r = simulate_dual_path(speed)
        print(f"{speed:>4}x {'dual path (target)':<22} {r['seams_per_s']:>8.2f} "
              f"{r['peak_step_pct']:>9.1f}% {r['clicks_per_s']:>9.2f}")


if __name__ == "__main__":
    main()