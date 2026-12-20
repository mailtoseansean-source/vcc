package dev.valeria.vcc.core.safety;

import org.junit.Test;

import static org.junit.Assert.*;

public class SafetyStateTest {
    @Test
    public void stopBlocksAndResumeClears() {
        SafetyState s = new SafetyState();
        assertTrue(s.blockReason().isEmpty());
        s.stop("End key");
        assertTrue(s.stopped());
        assertTrue(s.blockReason().orElseThrow().startsWith("Emergency stop is on"));
        assertTrue(s.blockReason().orElseThrow().contains("End key"));
        s.resume();
        assertFalse(s.stopped());
        assertTrue(s.blockReason().isEmpty());
    }

    @Test
    public void trustResetsWithSession() {
        SafetyState s = new SafetyState();
        assertFalse(s.trust());
        s.setTrust(true);
        assertTrue(s.trust());
        s.resetSession();
        assertFalse(s.trust());
    }

    @Test
    public void stopSurvivesSessionReset() {
        SafetyState s = new SafetyState();
        s.stop("x");
        s.resetSession();
        assertTrue(s.stopped());
    }

    // Review C1: the game thread re-checks the stop right before sending.
    @Test
    public void checkNotStoppedThrowsWhileStopped() {
        SafetyState s = new SafetyState();
        s.checkNotStopped();
        s.stop("End key");
        try {
            s.checkNotStopped();
            fail("expected the stop to block");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().startsWith("Emergency stop is on"));
        }
    }

    // Review M2: trust needs a typed code, so a clicked chat link can't turn it on.
    @Test
    public void trustNeedsTheTypedCodeInTime() {
        SafetyState s = new SafetyState();
        String code = s.beginTrust(1000);
        assertTrue(code.matches("[a-z]{4}"));
        assertFalse(s.confirmTrust("zzzz".equals(code) ? "yyyy" : "zzzz", 1500));
        assertFalse(s.trust());
        assertTrue(s.confirmTrust(code, 2000));
        assertTrue(s.trust());
    }

    @Test
    public void trustCodeExpiresAfter30Seconds() {
        SafetyState s = new SafetyState();
        String code = s.beginTrust(0);
        assertFalse(s.confirmTrust(code, 30_001));
        assertFalse(s.trust());
    }

    @Test
    public void trustCodeWorksOnce() {
        SafetyState s = new SafetyState();
        String code = s.beginTrust(0);
        assertTrue(s.confirmTrust(code, 10));
        s.setTrust(false);
        assertFalse(s.confirmTrust(code, 20));
    }
}
