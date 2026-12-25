package smp.defender.train;

import java.util.Locale;

/** What one part of the plugin costs the server: the time of each tick, and how many blocks it changed. Looks back one minute. */
final class Cost {
    private static final int BACK = 1200;
    private final float[] ms = new float[BACK];
    private final int[] blocks = new int[BACK];
    private int ticks, now;

    void time(Runnable job) {
        long from = System.nanoTime();
        now = 0;
        try { job.run(); }
        finally { ms[ticks % BACK] = (System.nanoTime() - from) / 1e6f; blocks[ticks % BACK] = now; ticks++; }
    }
    void changed(int n) { now += n; }

    double average() { int n = Math.min(ticks, BACK); double all = 0; for (int i = 0; i < n; i++) all += ms[i]; return n == 0 ? 0 : all / n; }
    double worst() { double most = 0; for (int i = 0; i < Math.min(ticks, BACK); i++) most = Math.max(most, ms[i]); return most; }
    String text() { return String.format(Locale.ROOT, "%.2f ms a tick on average, worst %.1f ms", average(), worst()); }
    /** The average of a minute, and the busiest tick. */
    String perSecond() { int n = Math.min(ticks, BACK), all = 0, most = 0; for (int i = 0; i < n; i++) { all += blocks[i]; most = Math.max(most, blocks[i]); } return String.format(Locale.ROOT, "%.0f a second, at most %d in one tick", n == 0 ? 0 : all * 20.0 / n, most); }
}
