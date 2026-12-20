package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.thread.MainThreadCallerCore;
import net.minecraft.server.MinecraftServer;

import java.time.Duration;
import java.util.concurrent.Callable;

/** Runs a task on the integrated server thread and waits; a task that hasn't started by the timeout never runs. */
public final class ServerCalls {
    private ServerCalls() {}

    public static <T> T call(MinecraftServer server, Callable<T> task) throws Exception {
        return new MainThreadCallerCore(server::execute, Duration.ofSeconds(20)).call(task);
    }
}
