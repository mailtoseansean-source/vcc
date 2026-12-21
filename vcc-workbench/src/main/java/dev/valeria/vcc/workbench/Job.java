package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

/** One running or finished process tree started by the helper. */
public final class Job {
    public enum State { RUNNING, DONE, FAILED, TIMED_OUT, CANCELLED, STOPPED, DISK_LIMIT }

    /** Folders the job may write and how much they may hold together (checked by the helper, not Windows). */
    volatile java.util.List<Path> writable = java.util.List.of();
    volatile long diskLimitBytes = Long.MAX_VALUE;
    volatile long diskUsedBytes;
    volatile String sandbox = "";
    /** True once every process of the job is gone and its sandbox was cleaned up (or is still used by another job). */
    volatile boolean released;
    /** Runs once when the job has ended and its processes are gone, before its sandbox is free again. */
    volatile java.util.function.Consumer<Job> afterEnd;

    private final String id;
    private final String kind;
    private final Path log;
    private final Instant started;
    private final Duration limit;
    private final dev.valeria.vcc.workbench.sandbox.Proc process;
    private volatile State state = State.RUNNING;
    private volatile Integer exitCode;
    private volatile Instant ended;
    private volatile boolean killing;
    private final java.io.Writer console;

    Job(String id, String kind, Path log, Instant started, Duration limit, dev.valeria.vcc.workbench.sandbox.Proc process, java.io.Writer console) {
        this.console = console;
        this.id = id;
        this.kind = kind;
        this.log = log;
        this.started = started;
        this.limit = limit;
        this.process = process;
    }

    public String id() { return id; }
    public String kind() { return kind; }
    public Path log() { return log; }
    public Instant started() { return started; }
    public Duration limit() { return limit; }
    public State state() { return state; }
    public Integer exitCode() { return exitCode; }
    dev.valeria.vcc.workbench.sandbox.Proc process() { return process; }

    /** What Windows actually enforces on this job. */
    public String enforcement() { return process.enforcement(); }

    public String stats() { return process.stats(); }

    public Duration elapsed() {
        return Duration.between(started, ended == null ? Instant.now() : ended);
    }

    /** Types one line into the job's console (servers only). */
    public synchronized void send(String line) throws IOException {
        if (console == null) throw new IOException("This job has no console.");
        if (state != State.RUNNING) throw new IOException("The job isn't running.");
        console.write(line);
        console.write("\n");
        console.flush();
    }

    /** Marks the job as being killed: from now on only the killer sets its end state. */
    void markKilling() {
        killing = true;
    }

    boolean killing() {
        return killing;
    }

    /** Sets the end state once; later calls keep the first one. */
    synchronized void finish(State s, Integer code) {
        if (state != State.RUNNING) return;
        exitCode = code;
        ended = Instant.now();
        state = s;
        notifyAll();
    }

    /** Waits up to {@code max} for the job to end. Returns the state at return. */
    public synchronized State waitFor(Duration max) throws InterruptedException {
        long deadline = System.nanoTime() + max.toNanos();
        while (state == State.RUNNING) {
            long left = deadline - System.nanoTime();
            if (left <= 0) break;
            wait(Math.max(1, left / 1_000_000));
        }
        return state;
    }

    /** Last {@code lines} lines of the output, redacted, at most 8,000 characters. Reads at most the last 64 KB of the log. */
    public String tail(int lines) {
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(log.toFile(), "r")) {
            long len = f.length();
            int take = (int) Math.min(len, 64 * 1024);
            byte[] b = new byte[take];
            f.seek(len - take);
            f.readFully(b);
            String[] all = new String(b, java.nio.charset.StandardCharsets.UTF_8).split("\\R", -1);
            int from = Math.max(take < len ? 1 : 0, all.length - lines - 1);
            StringBuilder out = new StringBuilder();
            for (String l : java.util.Arrays.copyOfRange(all, from, all.length)) out.append(Redactor.redact(l)).append('\n');
            String t = out.toString().strip();
            return t.length() > 8000 ? "..." + t.substring(t.length() - 8000) : t;
        } catch (java.io.FileNotFoundException e) {
            return "";
        } catch (IOException e) {
            return "(could not read the job log: " + e.getMessage() + ")";
        }
    }

}
