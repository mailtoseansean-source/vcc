package dev.valeria.vcc.client;

import dev.valeria.vcc.core.safety.Confirmations;
import dev.valeria.vcc.core.safety.OperationLog;
import dev.valeria.vcc.core.safety.SafetyState;
import dev.valeria.vcc.core.safety.Settings;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

/** Shared state for tools and commands. */
public final class VccContext {
    public final String version;
    public final Path configDir;
    public final SafetyState safety = new SafetyState();
    public final Confirmations confirmations = new Confirmations(java.time.Duration.ofSeconds(60));
    public final MessageLog messages = new MessageLog(100);
    public final MainThreadCaller main = new MainThreadCaller();
    public final OperationLog opsLog;
    /** Saved settings; auto mode (no Allow/Deny prompts) is on by default. */
    public final Settings settings;
    /** Client ticks since start; tools wait on it. */
    public final AtomicLong ticks = new AtomicLong();
    public volatile int port = -1;
    public volatile String serverProblem;
    public volatile Path tokenFile;
    public volatile Path bridgeJar;

    public VccContext(String version, Path configDir) {
        this.version = version;
        this.configDir = configDir;
        this.opsLog = new OperationLog(configDir.resolve("logs"), java.time.Clock.systemDefaultZone());
        this.settings = Settings.load(configDir.resolve("settings.json"));
    }

    /** True when Claude may act without an Allow/Deny prompt. */
    public boolean autoApproved() {
        return settings.autoApprove() || safety.trust();
    }

    /** Blocks the calling (non-game) thread until n more client ticks have passed, or the timeout. */
    public void waitTicks(int n, long timeoutMs) throws InterruptedException {
        long target = ticks.get() + n;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (ticks.get() < target && System.currentTimeMillis() < deadline) Thread.sleep(10);
    }
}
