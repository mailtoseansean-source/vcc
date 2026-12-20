package dev.valeria.vcc.core.safety;

import dev.valeria.vcc.core.mcp.SafetyGate;

import java.util.Optional;

/** Emergency stop and trust mode. Trust lasts one world session; the stop lasts until /vcc resume. */
public final class SafetyState implements SafetyGate {
    private static final long TRUST_CODE_MS = 30_000;
    private volatile String stopReason;
    private volatile boolean trust;
    private String trustCode;
    private long trustCodeExpires;
    private final java.security.SecureRandom random = new java.security.SecureRandom();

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

    /** Throws with the stop message while the emergency stop is on. Call on the game thread right before acting. */
    public void checkNotStopped() {
        Optional<String> r = blockReason();
        if (r.isPresent()) throw new IllegalStateException(r.get());
    }

    /** Starts turning trust on: returns a 4-letter code Sean must type within 30 s. */
    public synchronized String beginTrust(long nowMs) {
        StringBuilder b = new StringBuilder(4);
        for (int i = 0; i < 4; i++) b.append((char) ('a' + random.nextInt(26)));
        trustCode = b.toString();
        trustCodeExpires = nowMs + TRUST_CODE_MS;
        return trustCode;
    }

    /** Turns trust on when the code matches and hasn't expired. Each code works once. */
    public synchronized boolean confirmTrust(String code, long nowMs) {
        if (trustCode == null) return false;
        if (nowMs > trustCodeExpires) {
            trustCode = null;
            return false;
        }
        if (code == null || !trustCode.equals(code.trim().toLowerCase())) return false;
        trustCode = null;
        trust = true;
        return true;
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
