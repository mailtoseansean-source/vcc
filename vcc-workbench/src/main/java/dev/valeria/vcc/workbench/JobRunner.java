package dev.valeria.vcc.workbench;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Starts process trees, enforces time limits and the emergency stop, and kills whole trees. */
public final class JobRunner implements AutoCloseable {
    private static final DateTimeFormatter ID = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private final Path jobsDir;
    private final StopSwitch stop;
    private final WorkbenchLog log;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final AtomicInteger counter = new AtomicInteger();
    private final ScheduledExecutorService watcher = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "vcc-workbench-watcher");
        t.setDaemon(true);
        return t;
    });

    static final long DEFAULT_MAX_LOG_BYTES = 50L * 1024 * 1024;
    private final long maxLogBytes;

    public JobRunner(Path logsDir, StopSwitch stop, WorkbenchLog log) {
        this(logsDir, stop, log, DEFAULT_MAX_LOG_BYTES);
    }

    /** {@code maxLogBytes}: a job's log stops growing here; the rest of its output is read and dropped. */
    public JobRunner(Path logsDir, StopSwitch stop, WorkbenchLog log, long maxLogBytes) {
        this.maxLogBytes = maxLogBytes;
        this.jobsDir = logsDir.resolve("jobs");
        this.stop = stop;
        this.log = log;
        watcher.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    public Job start(String kind, List<String> command, Path dir, Map<String, String> env, Duration limit)
            throws WorkbenchException, IOException {
        return start(kind, command, dir, env, limit, false);
    }

    /** Like {@link #start}, but the job keeps a console Claude can type into with {@link Job#send}. */
    public Job startConsole(String kind, List<String> command, Path dir, Map<String, String> env, Duration limit)
            throws WorkbenchException, IOException {
        return start(kind, command, dir, env, limit, true);
    }

    private Job start(String kind, List<String> command, Path dir, Map<String, String> env, Duration limit, boolean console)
            throws WorkbenchException, IOException {
        Optional<String> blocked = stop.blockReason();
        if (blocked.isPresent()) throw new WorkbenchException(blocked.get());
        String id = kind + "-" + LocalDateTime.now().format(ID) + "-" + counter.incrementAndGet();
        Files.createDirectories(jobsDir);
        Path logFile = jobsDir.resolve(id + ".log");
        ProcessBuilder pb = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true);
        pb.environment().putAll(env);
        Process p = pb.start();
        java.io.Writer in = null;
        if (console) in = new java.io.OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8);
        else p.getOutputStream().close(); // build jobs get no console input
        Job job = new Job(id, kind, logFile, Instant.now(), limit, p, in);
        jobs.put(id, job);
        Thread pump = new Thread(() -> pump(job), "vcc-workbench-" + id);
        pump.setDaemon(true);
        pump.start();
        JsonObject d = new JsonObject();
        d.addProperty("id", id);
        d.addProperty("command", String.join(" ", command));
        d.addProperty("dir", dir.toString());
        d.addProperty("limitSeconds", limit.toSeconds());
        log.event("job_start", d);
        return job;
    }

    private void pump(Job job) {
        // Lines of at most Redactor.MAX_LINE characters, redacted before they touch the disk, up to maxLogBytes.
        try (java.io.Reader in = new InputStreamReader(job.process().getInputStream(), StandardCharsets.UTF_8);
             BufferedWriter out = Files.newBufferedWriter(job.log(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            char[] buf = new char[8192];
            StringBuilder line = new StringBuilder();
            long written = 0;
            boolean cut = false;
            int n;
            while ((n = in.read(buf)) != -1) {
                for (int i = 0; i < n; i++) {
                    char c = buf[i];
                    boolean end = c == '\n';
                    if (!end && c != '\r') line.append(c);
                    if (end || line.length() >= Redactor.MAX_LINE) {
                        if (!cut) {
                            String text = Redactor.redact(line.toString());
                            written += text.length() + 1;
                            if (written > maxLogBytes) {
                                cut = true;
                                out.write("[log cut at " + maxLogBytes + " bytes: the job kept running, its output was dropped]");
                            } else {
                                out.write(text);
                            }
                            out.newLine();
                        }
                        line.setLength(0);
                    }
                }
                out.flush();
            }
            if (!cut && line.length() > 0) out.write(Redactor.redact(line.toString()));
        } catch (IOException ignored) {
            // the process was killed; its output ends here
        }
        try {
            int code = job.process().waitFor();
            if (!job.killing()) job.finish(code == 0 ? Job.State.DONE : Job.State.FAILED, code);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        JsonObject d = new JsonObject();
        d.addProperty("id", job.id());
        d.addProperty("state", job.state().name());
        d.addProperty("exitCode", job.exitCode());
        d.addProperty("seconds", job.elapsed().toSeconds());
        if (!job.killing()) log.event("job_end", d);
    }

    private void tick() {
        try {
            if (stop.isOn() && jobs.values().stream().anyMatch(j -> j.state() == Job.State.RUNNING)) {
                killAll(Job.State.STOPPED, "emergency stop");
            }
            for (Job j : jobs.values()) {
                if (j.state() == Job.State.RUNNING && j.elapsed().compareTo(j.limit()) > 0) kill(j, Job.State.TIMED_OUT);
            }
        } catch (RuntimeException e) {
            System.err.println("[vcc-workbench] watcher: " + e);
        }
    }

    public Optional<Job> get(String id) {
        return Optional.ofNullable(jobs.get(id));
    }

    public List<Job> all() {
        return jobs.values().stream().sorted((a, b) -> a.started().compareTo(b.started())).toList();
    }

    public boolean cancel(String id) {
        Job j = jobs.get(id);
        if (j == null || j.state() != Job.State.RUNNING) return false;
        kill(j, Job.State.CANCELLED);
        return true;
    }

    public void killAll(Job.State as, String why) {
        for (Job j : jobs.values()) if (j.state() == Job.State.RUNNING) kill(j, as);
        JsonObject d = new JsonObject();
        d.addProperty("why", why);
        log.event("kill_all", d);
    }

    /** Kills the tree first, so a caller woken by the end state never sees a live child. */
    private void kill(Job j, Job.State as) {
        j.markKilling();
        ProcessHandle h = j.process().toHandle();
        List<ProcessHandle> tree = h.descendants().toList();
        killTree(h);
        for (ProcessHandle c : tree) {
            try {
                c.onExit().get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // gone or unkillable; nothing more to do from here
            }
        }
        try {
            j.process().waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        j.finish(as, null);
        JsonObject d = new JsonObject();
        d.addProperty("id", j.id());
        d.addProperty("state", as.name());
        d.addProperty("seconds", j.elapsed().toSeconds());
        log.event("job_end", d);
    }

    /** Children first, then the process itself. */
    public static void killTree(ProcessHandle h) {
        h.descendants().forEach(ProcessHandle::destroyForcibly);
        h.destroyForcibly();
    }

    @Override public void close() {
        watcher.shutdownNow();
        for (Job j : jobs.values()) if (j.state() == Job.State.RUNNING) kill(j, Job.State.STOPPED);
    }
}
