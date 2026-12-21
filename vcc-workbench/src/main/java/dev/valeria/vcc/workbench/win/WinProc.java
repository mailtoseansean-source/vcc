package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.sandbox.Proc;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.time.Duration;

import static dev.valeria.vcc.workbench.win.Win32.*;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * A process running in its own Job Object and AppContainer. Closing it closes the job handle, and because the
 * job has KILL_ON_JOB_CLOSE, Windows ends every process still in it. If the helper itself dies, Windows closes
 * the handle and the same happens.
 */
final class WinProc implements Proc {
    private static final int BUF = 64 * 1024;
    private final Arena arena = Arena.ofShared();
    /** Guards handle lifetime. Held only briefly: never across a blocking call. kill() and stats() use it. */
    private final java.util.concurrent.locks.ReentrantReadWriteLock handles = new java.util.concurrent.locks.ReentrantReadWriteLock();
    /** Serializes console writes. A write can block on a full pipe; kill() never waits for this lock. */
    private final Object writeLock = new Object();
    private final MemorySegment job;
    private final MemorySegment process;
    private final MemorySegment outRead;
    /**
     * Held by the reader for the whole ReadFile call. close() closes outRead only while holding it, so the reader can
     * never call ReadFile on a handle number that was closed and reused for something else.
     */
    private volatile boolean outReadClosed;
    private final java.util.concurrent.locks.ReentrantLock readerLock = new java.util.concurrent.locks.ReentrantLock();
    private MemorySegment inWrite;
    private final long pid;
    private final String enforcement;
    private volatile Integer exit;
    private volatile boolean closed;
    private volatile String finalStats = "";
    private final InputStream output;
    private final OutputStream input;

    /** The AppContainer's own storage folder; set by the launcher right after start. */
    volatile Path storage;
    /** Set by the launcher; runs once after the job is closed. */
    volatile Runnable onClosed;

    @Override public java.util.List<Path> extraStorage() {
        Path s = storage;
        return s == null ? java.util.List.of() : java.util.List.of(s);
    }

    WinProc(MemorySegment job, MemorySegment process, MemorySegment outRead, MemorySegment inWrite, long pid, String enforcement) {
        this.job = job;
        this.process = process;
        this.outRead = outRead;
        this.inWrite = inWrite;
        this.pid = pid;
        this.enforcement = enforcement;
        MemorySegment rbuf = arena.allocate(BUF, 8);
        MemorySegment rcount = arena.allocate(JAVA_INT);
        MemorySegment rstate = arena.allocate(CAPTURE);
        this.output = new InputStream() {
            @Override public int read() throws IOException {
                byte[] one = new byte[1];
                int n = read(one, 0, 1);
                return n < 0 ? -1 : one[0] & 0xFF;
            }

            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                if (closed) return -1;
                while (true) {
                    int ok, got = 0, err = 0;
                    readerLock.lock();
                    try {
                        if (outReadClosed) return -1;
                        ok = (int) ReadFile.invoke(rstate, outRead, rbuf, Math.min(len, BUF), rcount, MemorySegment.NULL);
                        if (ok == 0) err = lastError(rstate);
                        if (ok != 0) {
                            got = rcount.get(JAVA_INT, 0);
                            if (got > 0) MemorySegment.copy(rbuf, JAVA_BYTE, 0, b, off, got); // still under the lock: close() can't free rbuf meanwhile
                        }
                    } catch (Throwable t) {
                        throw new IOException(t);
                    } finally {
                        readerLock.unlock();
                    }
                    if (ok == 0) {
                        if (err == ERROR_BROKEN_PIPE) return -1; // every writer ended
                        throw new IOException(fail("ReadFile", err).getMessage());
                    }
                    if (got > 0) return got;
                }
            }
        };
        this.input = new OutputStream() {
            @Override public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override public void write(byte[] b, int off, int len) throws IOException {
                synchronized (writeLock) {
                    // Read lock: close() waits for this write to fail or finish; once the job is killed the pipe
                    // breaks and WriteFile returns, so close() never waits long. kill() needs no lock here.
                    handles.readLock().lock();
                    try {
                        if (closed || isNull(WinProc.this.inWrite)) throw new IOException("The process's input is closed.");
                        try (Arena a = Arena.ofConfined()) {
                            MemorySegment buf = a.allocate(Math.max(1, len));
                            MemorySegment.copy(b, off, buf, JAVA_BYTE, 0, len);
                            MemorySegment n = a.allocate(JAVA_INT);
                            MemorySegment st = a.allocate(CAPTURE);
                            int done = 0;
                            while (done < len) {
                                int ok = (int) WriteFile.invoke(st, WinProc.this.inWrite, buf.asSlice(done), len - done, n, MemorySegment.NULL);
                                if (ok == 0) throw new IOException(fail("WriteFile", lastError(st)).getMessage());
                                done += n.get(JAVA_INT, 0);
                            }
                        } catch (IOException e) {
                            throw e;
                        } catch (Throwable t) {
                            throw new IOException(t);
                        }
                    } finally {
                        handles.readLock().unlock();
                    }
                }
            }

            @Override public void close() {
                synchronized (writeLock) {
                    handles.writeLock().lock();
                    try {
                        closeQuietly(WinProc.this.inWrite);
                        WinProc.this.inWrite = MemorySegment.NULL;
                    } finally {
                        handles.writeLock().unlock();
                    }
                }
            }
        };
    }

    /**
     * When the main process ends, whatever it left running in the job is ended too (after a 2 s grace), so a stray
     * child can't keep the job's output open or outlive the job.
     */
    void watchMainExit() {
        Thread t = new Thread(() -> {
            try {
                while (!waitFor(Duration.ofMinutes(10))) {
                    if (closed) return;
                }
                if (closed) return;
                Thread.sleep(2000);
                kill();
            } catch (InterruptedException ignored) {
                // helper shutting down; close() ends the job
            }
        }, "vcc-workbench-exit-" + pid);
        t.setDaemon(true);
        t.start();
    }

    @Override public InputStream output() { return output; }
    @Override public OutputStream input() { return input; }
    @Override public long pid() { return pid; }
    @Override public String enforcement() { return enforcement; }

    @Override public boolean waitFor(Duration max) throws InterruptedException {
        // Waits in slices of at most 1 s, holding the read lock only for each short wait, so close() is never
        // blocked for long and the process handle is never used after it is closed.
        long end = System.nanoTime() + max.toNanos();
        while (true) {
            if (exit != null || closed) return true;
            long left = (end - System.nanoTime()) / 1_000_000;
            handles.readLock().lock();
            try {
                if (exit != null || closed) return true;
                if (waitSlice(Math.max(0, Math.min(1000, left)))) return true;
            } finally {
                handles.readLock().unlock();
            }
            if (left <= 0) return false;
        }
    }

    private boolean waitSlice(long ms) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            int r = (int) WaitForSingleObject.invoke(st, process, (int) ms);
            if (r == WAIT_TIMEOUT) return false;
            if (r != WAIT_OBJECT_0) return false;
            MemorySegment code = a.allocate(JAVA_INT);
            int ok = (int) GetExitCodeProcess.invoke(st, process, code);
            exit = ok == 0 ? -1 : code.get(JAVA_INT, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override public int exitCode() {
        if (exit == null) throw new IllegalStateException("still running");
        return exit;
    }

    @Override public void kill() {
        // Only waits for close() (short); never for a console write.
        handles.readLock().lock();
        try {
            if (closed) return;
            try (Arena a = Arena.ofConfined()) {
                int ignored = (int) TerminateJobObject.invoke(a.allocate(CAPTURE), job, 1);
            } catch (Throwable ignored) {
                // close() still ends the job through KILL_ON_JOB_CLOSE
            }
        } finally {
            handles.readLock().unlock();
        }
    }

    @Override public String stats() {
        if (closed) return finalStats;
        handles.readLock().lock();
        try {
            return closed ? finalStats : readStats();
        } finally {
            handles.readLock().unlock();
        }
    }

    private volatile boolean allGone;

    @Override public boolean allGone() {
        return allGone;
    }

    /** Processes Windows still counts in the job, or -1 if it can't say. */
    private int activeProcesses() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment acc = a.allocate(ACCOUNTING_SIZE, 8);
            if ((int) QueryInformationJobObject.invoke(st, job, JobObjectBasicAccountingInformation, acc, (int) ACCOUNTING_SIZE, MemorySegment.NULL) == 0) return -1;
            return acc.get(JAVA_INT, 40);
        } catch (Throwable t) {
            return -1;
        }
    }

    private String readStats() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment ext = a.allocate(EXT_LIMIT_SIZE, 8);
            MemorySegment acc = a.allocate(ACCOUNTING_SIZE, 8);
            int ok1 = (int) QueryInformationJobObject.invoke(st, job, JobObjectExtendedLimitInformation, ext, (int) EXT_LIMIT_SIZE, MemorySegment.NULL);
            int ok2 = (int) QueryInformationJobObject.invoke(st, job, JobObjectBasicAccountingInformation, acc, (int) ACCOUNTING_SIZE, MemorySegment.NULL);
            if (ok1 == 0 || ok2 == 0) return "";
            long peakMb = ext.get(JAVA_LONG, EXT_PEAK_JOB_MEMORY) / (1024 * 1024);
            long cpuMs = (acc.get(JAVA_LONG, 0) + acc.get(JAVA_LONG, 8)) / 10_000;
            int total = acc.get(JAVA_INT, 36);
            return "peak memory " + peakMb + " MB, CPU time " + cpuMs / 1000 + " s, processes started " + total;
        } catch (Throwable t) {
            return "";
        }
    }

    @Override public void close() {
        // End the job first (no lock needed), so a writer blocked on a full pipe fails and releases its read lock.
        kill();
        handles.writeLock().lock();
        try {
            if (closed) return;
            finalStats = readStats();
            for (int i = 0; i < 200 && !(allGone = activeProcesses() == 0); i++) { // ending a process takes a moment; at most 10 s
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            closed = true;
            closeQuietly(job); // KILL_ON_JOB_CLOSE: anything still in the job ends here
            closeQuietly(process);
            closeQuietly(inWrite);
            inWrite = MemorySegment.NULL;
        } finally {
            handles.writeLock().unlock();
        }
        if (onClosed != null) onClosed.run();
        // The job is dead, so every writer of the pipe is gone and a reader inside ReadFile gets ERROR_BROKEN_PIPE and
        // lets go. If it still hasn't after 10 s, leave the handle open (a small leak) rather than close it under it.
        try {
            if (readerLock.tryLock(10, java.util.concurrent.TimeUnit.SECONDS)) {
                try {
                    if (!outReadClosed) {
                        outReadClosed = true;
                        closeQuietly(outRead);
                    }
                } finally {
                    readerLock.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            arena.close();
        } catch (IllegalStateException stillReading) {
            // a reader is still inside ReadFile; its buffers are freed when the helper exits
        }
    }
}
