package com.netlimit.app;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/** Shared pacing limiter. kbps <= 0 means unlimited. */
final class Bucket {
    private volatile int kbps;
    private long nextFree = System.nanoTime();
    private final ReentrantLock turn = new ReentrantLock(true);
    final AtomicLong total = new AtomicLong();

    void set(int kbps) { this.kbps = kbps; }

    int chunk(int max) {
        int k = kbps;
        if (k <= 0) return max;
        // about 1/5 second of data per chunk
        return (int) Math.max(25, Math.min(Math.min(max, 16384), k * 25L));
    }

    void take(int bytes) throws InterruptedException {
        if (kbps <= 0) { total.addAndGet(bytes); return; }
        turn.lockInterruptibly();
        try {
            long start = System.nanoTime();
            while (true) {
                int k = kbps;
                if (k <= 0) break;
                long now = System.nanoTime();
                if (nextFree < start) nextFree = start;
                long wait = nextFree - now;
                if (wait <= 0) { nextFree += bytes * 8_000_000L / k; break; }
                Thread.sleep(Math.min(wait / 1_000_000 + 1, 100));
            }
        } finally { turn.unlock(); }
        total.addAndGet(bytes);
    }
}
