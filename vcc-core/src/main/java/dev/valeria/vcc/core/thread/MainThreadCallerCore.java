package dev.valeria.vcc.core.thread;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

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
        AtomicInteger state = new AtomicInteger(PENDING);
        mainThread.execute(() -> {
            if (!state.compareAndSet(PENDING, STARTED)) return; // the caller gave up: never run late
            try {
                result.complete(task.call());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            if (state.compareAndSet(PENDING, ABANDONED)) {
                throw new TimeoutException("The game didn't respond within " + (timeout.toMillis() / 1000.0) + " s (frozen, paused on a loading screen, or busy).");
            }
            // It already started on the game thread, so its result is the truth: wait for it.
            try {
                return result.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException stillRunning) {
                throw new TimeoutException("The game started the action but didn't finish it within " + (2 * timeout.toMillis() / 1000.0)
                        + " s. It may have happened; check the world.");
            } catch (ExecutionException e2) {
                throw unwrap(e2);
            }
        } catch (ExecutionException e) {
            throw unwrap(e);
        }
    }

    private static final int PENDING = 0, STARTED = 1, ABANDONED = 2;

    private static Exception unwrap(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof Exception ex) return ex;
        if (cause instanceof Error err) throw err;
        return e;
    }
}
