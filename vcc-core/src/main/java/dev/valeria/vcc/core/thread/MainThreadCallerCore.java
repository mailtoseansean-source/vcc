package dev.valeria.vcc.core.thread;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs a task on the game thread and waits for it, giving up after a timeout. */
public final class MainThreadCallerCore {
    private final Executor mainThread;
    private final Duration timeout;

    public MainThreadCallerCore(Executor mainThread, Duration timeout) {
        this.mainThread = mainThread;
        this.timeout = timeout;
    }

    public <T> T call(Callable<T> task) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        AtomicBoolean abandoned = new AtomicBoolean();
        mainThread.execute(() -> {
            if (abandoned.get()) return;
            try {
                result.complete(task.call());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            abandoned.set(true);
            throw new TimeoutException("The game didn't respond within " + (timeout.toMillis() / 1000.0) + " s (frozen, paused on a loading screen, or busy).");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) throw ex;
            if (cause instanceof Error err) throw err;
            throw e;
        }
    }
}
