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
}
