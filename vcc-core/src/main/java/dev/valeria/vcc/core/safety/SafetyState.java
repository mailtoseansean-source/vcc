package dev.valeria.vcc.core.safety;

import dev.valeria.vcc.core.mcp.SafetyGate;

import java.util.Optional;

/** Emergency stop and trust mode. Trust lasts one world session; the stop lasts until /vcc resume. */
public final class SafetyState implements SafetyGate {
    private volatile String stopReason;
    private volatile boolean trust;

    public void stop(String why) {
        stopReason = why == null || why.isBlank() ? "stopped" : why;
    }

    public void resume() {
        stopReason = null;
    }

    public boolean stopped() {
        return stopReason != null;
    }

    public void setTrust(boolean on) {
        trust = on;
    }

    public boolean trust() {
        return trust;
    }

    /** Called on joining or leaving a world. */
    public void resetSession() {
        trust = false;
    }

    @Override
    public Optional<String> blockReason() {
        String r = stopReason;
        return r == null ? Optional.empty()
                : Optional.of("Emergency stop is on (" + r + "). Sean can type /vcc resume in game to continue.");
    }
}
