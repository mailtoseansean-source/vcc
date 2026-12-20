package dev.valeria.vcc.core.safety;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;

/** Sliding one-second window. */
public final class RateLimiter {
    private final int perSecond;
    private final Clock clock;
    private final Deque<Long> stamps = new ArrayDeque<>();

    public RateLimiter(int perSecond, Clock clock) {
        this.perSecond = perSecond;
        this.clock = clock;
    }

    public synchronized boolean tryAcquire() {
        long now = clock.millis();
        while (!stamps.isEmpty() && now - stamps.peekFirst() >= 1000) stamps.pollFirst();
        if (stamps.size() >= perSecond) return false;
        stamps.addLast(now);
        return true;
    }
}
