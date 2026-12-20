package dev.valeria.vcc.core.thread;

import org.junit.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class MainThreadCallerCoreTest {
    @Test
    public void taskOnNeverRunningExecutorTimesOut() throws Exception {
        MainThreadCallerCore c = new MainThreadCallerCore(r -> {}, Duration.ofMillis(100));
        long start = System.nanoTime();
        try {
            c.call(() -> 1);
            fail("expected a timeout");
        } catch (TimeoutException e) {
            assertTrue(e.getMessage().contains("didn't respond"));
        }
        assertTrue(System.nanoTime() - start < 2_000_000_000L);
    }

    @Test
    public void normalTaskReturnsValue() throws Exception {
        MainThreadCallerCore c = new MainThreadCallerCore(Runnable::run, Duration.ofSeconds(1));
        assertEquals(Integer.valueOf(42), c.call(() -> 42));
    }

    @Test(expected = IllegalStateException.class)
    public void taskExceptionIsRethrown() throws Exception {
        new MainThreadCallerCore(Runnable::run, Duration.ofSeconds(1)).call(() -> { throw new IllegalStateException("x"); });
    }

    @Test
    public void lateTaskIsSkipped() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        Executor later = queued::add;
        MainThreadCallerCore c = new MainThreadCallerCore(later, Duration.ofMillis(50));
        AtomicInteger ran = new AtomicInteger();
        try {
            c.call(ran::incrementAndGet);
            fail();
        } catch (TimeoutException expected) {
            // fine
        }
        queued.forEach(Runnable::run);
        assertEquals(0, ran.get());
    }

    // Review M3: a task that already started must finish and report, never time out and run anyway.
    @Test
    public void startedTaskIsWaitedFor() throws Exception {
        MainThreadCallerCore c = new MainThreadCallerCore(r -> new Thread(r).start(), Duration.ofMillis(100));
        assertEquals("done", c.call(() -> {
            Thread.sleep(150); // starts at once, finishes after the first 100 ms window
            return "done";
        }));
    }

    @Test
    public void startedTaskThatNeverFinishesSaysItMayHaveHappened() throws Exception {
        MainThreadCallerCore c = new MainThreadCallerCore(r -> new Thread(r).start(), Duration.ofMillis(50));
        try {
            c.call(() -> {
                Thread.sleep(1000);
                return 1;
            });
            fail();
        } catch (TimeoutException e) {
            assertTrue(e.getMessage().contains("may have happened"));
        }
    }
}
