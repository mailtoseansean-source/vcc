package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** One running or finished process tree started by the helper. */
public final class Job {
    public enum State { RUNNING, DONE, FAILED, TIMED_OUT, CANCELLED, STOPPED }

    private final String id;
    private final String kind;
    private final Path log;
    private final Instant started;
    private final Duration limit;
    private final Process process;
    private volatile State state = State.RUNNING;
    private volatile Integer exitCode;
    private volatile Instant ended;
    private volatile boolean killing;

    Job(String id, String kind, Path log, Instant started, Duration limit, Process process) {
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
    Process process() { return process; }

    public Duration elapsed() {
        return Duration.between(started, ended == null ? Instant.now() : ended);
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

    /** Last {@code lines} lines of the output, redacted. */
    public String tail(int lines) {
        try {
            if (!Files.exists(log)) return "";
            List<String> all = Files.readAllLines(log, java.nio.charset.StandardCharsets.UTF_8);
            return Redactor.redact(String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size())));
        } catch (IOException e) {
            return "(could not read the job log: " + e.getMessage() + ")";
        }
    }
}
