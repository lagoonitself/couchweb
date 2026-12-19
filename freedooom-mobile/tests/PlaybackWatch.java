package com.freedooom.tv;

/** Legacy comparison fixture; website playback no longer has a stall timer. */
final class PlaybackWatch {
    private int stalled;
    private double last = -1;
    private boolean started, userPaused, awaitingPlay;
    private int errors;

    void control(String command) {
        if ("toggle".equals(command) || "pause".equals(command) || "play".equals(command)) {
            userPaused = "pause".equals(command) || ("toggle".equals(command) && !userPaused);
            awaitingPlay = !userPaused;
        }
        stalled = 0;
        last = -1;
    }

    boolean timedOut(double position, boolean paused, boolean ended, boolean error) {
        if (ended) return false;
        if (position >= 0 && last >= 0 && position > last && !paused) {
            started = true;
            stalled = 0;
            userPaused = false;
            awaitingPlay = false;
        }
        last = position;
        errors = error ? errors + 1 : 0;
        if (errors >= 3) return true;
        // Respect pauses from the provider UI unless we explicitly requested playback.
        if (paused && started && !awaitingPlay) userPaused = true;
        if (paused && userPaused) return false;
        return ++stalled >= (started ? 45 : 30);
    }
}
