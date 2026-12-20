package dev.valeria.vcc.core.safety;

import org.junit.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.Assert.*;

public class RateLimiterTest {
    /** A clock the test moves by hand. */
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-20T12:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void advance(Duration d) { now = now.plus(d); }
    }

    @Test
    public void allowsFivePerSecond() {
        MutableClock clock = new MutableClock();
        RateLimiter r = new RateLimiter(5, clock);
        for (int i = 0; i < 5; i++) assertTrue("call " + i, r.tryAcquire());
        assertFalse(r.tryAcquire());
        clock.advance(Duration.ofMillis(999));
        assertFalse(r.tryAcquire());
        clock.advance(Duration.ofMillis(1));
        assertTrue(r.tryAcquire());
    }
}
