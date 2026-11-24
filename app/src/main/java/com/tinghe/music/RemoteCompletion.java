package com.tinghe.music;

final class RemoteCompletion {
    private RemoteCompletion() {}

    static boolean finished(long duration, long lastPosition, long lastPlayingReport, long now,
                            long reportedPosition, boolean requestedPlay) {
        if (!requestedPlay || duration <= 0 || lastPlayingReport <= 0) return false;
        long elapsed = Math.max(0, Math.min(5_000, now - lastPlayingReport));
        return Math.max(reportedPosition, lastPosition + elapsed) >= duration - 1_000;
    }
}
