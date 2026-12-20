package dev.valeria.vcc.client;

import dev.valeria.vcc.core.thread.MainThreadCallerCore;
import net.minecraft.client.Minecraft;

import java.time.Duration;
import java.util.concurrent.Callable;

/** Runs world reads and writes on the game thread; gives up after 10 s so the HTTP thread stays free. */
public final class MainThreadCaller {
    private final MainThreadCallerCore core =
            new MainThreadCallerCore(r -> Minecraft.getInstance().execute(r), Duration.ofSeconds(10));

    public <T> T call(Callable<T> task) throws Exception {
        return core.call(task);
    }

    public void run(Runnable task) throws Exception {
        core.call(() -> {
            task.run();
            return null;
        });
    }
}
