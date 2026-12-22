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

import dev.valeria.vcc.workbench.sandbox.LaunchSpec;
import dev.valeria.vcc.workbench.sandbox.Launcher;
import dev.valeria.vcc.workbench.sandbox.Limits;
import dev.valeria.vcc.workbench.sandbox.PlainLauncher;
import dev.valeria.vcc.workbench.sandbox.Proc;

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
    /** All job logs together stay under this; the oldest are deleted first. */
    static final long MAX_JOB_LOGS_BYTES = 1024L * 1024 * 1024;
    static final int MAX_JOB_LOGS = 300;
    /** Below this much free space on the workspace drive, running jobs are stopped and new ones refused. */
    private volatile long minFreeBytes = Settings.DEFAULTS.minFreeBytes();
    static long diskEverySeconds = 20;
    private final ScheduledExecutorService disk = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "vcc-workbench-disk");
        t.setDaemon(true);
        return t;
    });
    private final long maxLogBytes;
    private final Launcher launcher;

    /** Plain processes: tests only. */
    public JobRunner(Path logsDir, StopSwitch stop, WorkbenchLog log) {
        this(logsDir, stop, log, DEFAULT_MAX_LOG_BYTES, new PlainLauncher());
    }

    public JobRunner(Path logsDir, StopSwitch stop, WorkbenchLog log, long maxLogBytes) {
        this(logsDir, stop, log, maxLogBytes, new PlainLauncher());
    }

    /** {@code maxLogBytes}: a job's log stops growing here; the rest of its output is read and dropped. */
    public JobRunner(Path logsDir, StopSwitch stop, WorkbenchLog log, long maxLogBytes, Launcher launcher) {
        this.maxLogBytes = maxLogBytes;
        this.launcher = launcher;
        this.jobsDir = logsDir.resolve("jobs");
        this.stop = stop;
        this.log = log;
        watcher.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
        disk.scheduleWithFixedDelay(this::diskTick, diskEverySeconds, diskEverySeconds, TimeUnit.SECONDS);
        pruneJobLogs();
    }

    public Job start(String kind, List<String> command, Path dir, Map<String, String> env, Duration limit)
            throws WorkbenchException, IOException {
        return start(kind, testSpec(command, dir, env), limit, false, null);
    }

    public Job start(String kind, LaunchSpec spec, Duration limit) throws WorkbenchException, IOException {
        return start(kind, spec, limit, false, null);
    }

    /** afterEnd runs once the job's processes are gone, while its sandbox still counts as busy. */
    public Job start(String kind, LaunchSpec spec, Duration limit, java.util.function.Consumer<Job> afterEnd) throws WorkbenchException, IOException {
        return start(kind, spec, limit, false, afterEnd);
    }

    public Job startConsole(String kind, LaunchSpec spec, Duration limit) throws WorkbenchException, IOException {
        return start(kind, spec, limit, true, null);
    }

    public String launcherDescription() {
        return launcher.describe();
    }

    public String setupNeeded(Path workspace) {
        return launcher.setupNeeded(workspace);
    }

    public String sandboxSelfTest(Path workspace) throws Exception {
        return launcher.selfTest(workspace);
    }

    private static LaunchSpec testSpec(List<String> command, Path dir, Map<String, String> env) {
        return new LaunchSpec(command, dir, env, Limits.BUILD, "vcc.test", List.of(dir), List.of(), true);
    }

    /** Like {@link #start}, but the job keeps a console Claude can type into with {@link Job#send}. */
    public Job startConsole(String kind, List<String> command, Path dir, Map<String, String> env, Duration limit)
            throws WorkbenchException, IOException {
        return start(kind, testSpec(command, dir, env), limit, true, null);
    }

    /** Keeps a sandbox free of other jobs until closed. Empty until reserve() fills it. */
    public static final class Hold implements AutoCloseable {
        private JobRunner runner;
        private String sandbox;

        @Override public void close() {
            JobRunner r = runner;
            if (r == null) return;
            runner = null;
            synchronized (r) {
                r.reserved.remove(sandbox, this);
            }
        }
    }

    private final java.util.Map<String, Hold> reserved = new java.util.HashMap<>(); // guarded by this

    /**
     * Claims a sandbox before its files are read for approval. Refused while a job is running there or another
     * request holds it. A job that just ended counts until its last process is gone and its sandbox is released.
     */
    public synchronized void reserve(String sandbox, Hold hold) throws WorkbenchException, InterruptedException {
        if (reserved.containsKey(sandbox)) {
            throw new WorkbenchException("Another request for sandbox " + sandbox + " is being checked or approved right now. Wait for it to finish.");
        }
        long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        for (Job other; (other = unreleased(sandbox)) != null; ) {
            long left = (end - System.nanoTime()) / 1_000_000;
            if (other.state() == Job.State.RUNNING || left <= 0) {
                throw new WorkbenchException("Another job (" + other.id() + ") is still running in sandbox " + sandbox + ". Wait for it or cancel it first.");
            }
            wait(left);
            if (reserved.containsKey(sandbox)) {
                throw new WorkbenchException("Another request for sandbox " + sandbox + " is being checked or approved right now. Wait for it to finish.");
            }
        }
        hold.runner = this;
        hold.sandbox = sandbox;
        reserved.put(sandbox, hold);
    }

    /** Waits until the job's processes are gone and its afterEnd step is done. False if that takes too long. */
    public synchronized boolean awaitReleased(Job job, Duration max) throws InterruptedException {
        long end = System.nanoTime() + max.toNanos();
        while (!job.released) {
            long left = (end - System.nanoTime()) / 1_000_000;
            if (left <= 0) return false;
            wait(left);
        }
        return true;
    }

    private Job unreleased(String sandbox) {
        for (Job j : jobs.values()) if (sandbox.equals(j.sandbox) && !j.released) return j;
        return null;
    }

    private synchronized Job start(String kind, LaunchSpec spec, Duration limit, boolean console, java.util.function.Consumer<Job> afterEnd)
            throws WorkbenchException, IOException {
        Optional<String> blocked = stop.blockReason();
        if (blocked.isPresent()) throw new WorkbenchException(blocked.get());
        // One job per sandbox (the relay runs beside its server): a build can't change files while another run of
        // the same project is being checked or started.
        for (Job other : jobs.values()) {
            if (other.state() == Job.State.RUNNING && spec.sandboxName().equals(other.sandbox) && !kind.equals("relay") && !other.kind().equals("relay")) {
                throw new WorkbenchException("Another job (" + other.id() + ") is still running in sandbox " + spec.sandboxName() + ". Wait for it or cancel it first.");
            }
        }
        if (freeBytes() < minFreeBytes) {
            throw new WorkbenchException("Less than " + Backups.mb(minFreeBytes) + " free on the workspace drive, so no job starts. Free some space first (the limit is disk.floor.gb in " + Settings.FILE + ").");
        }
        String id = kind + "-" + LocalDateTime.now().format(ID) + "-" + counter.incrementAndGet();
        Files.createDirectories(jobsDir);
        Path logFile = jobsDir.resolve(id + ".log");
        Proc p = launcher.launch(spec); // fails closed: throws if any limit or restriction can't be applied
        Job job;
        try {
            java.io.Writer in = null;
            if (console) in = new java.io.OutputStreamWriter(p.input(), StandardCharsets.UTF_8);
            else p.input().close(); // build jobs get no console input
            job = new Job(id, kind, logFile, Instant.now(), limit, p, in);
            List<Path> writable = new java.util.ArrayList<>(spec.readWrite());
            writable.addAll(p.extraStorage());
            job.writable = List.copyOf(writable);
            job.sandbox = spec.sandboxName();
            job.afterEnd = afterEnd;
            job.diskLimitBytes = spec.limits().diskMb() * 1024L * 1024L;
            jobs.put(id, job);
            pruneJobLogs();
        Thread pump = new Thread(() -> pump(job), "vcc-workbench-" + id);
            pump.setDaemon(true);
            pump.start();
        } catch (RuntimeException | Error | IOException e) {
            p.kill();
            p.close();
            throw e;
        }
        JsonObject d = new JsonObject();
        d.addProperty("id", id);
        d.addProperty("command", String.join(" ", spec.command()));
        d.addProperty("dir", spec.dir().toString());
        d.addProperty("sandbox", spec.sandboxName());
        d.addProperty("network", spec.network());
        d.addProperty("enforcement", p.enforcement());
        d.addProperty("limitSeconds", limit.toSeconds());
        log.event("job_start", d);
        return job;
    }

    /**
     * Once no other running job uses the sandbox, the launcher removes what it kept outside the workspace.
     * Synchronized with start(), so a new job in the same sandbox can't start halfway through a release.
     */
    private synchronized void releaseIfIdle(Job ended) {
        try {
            String sandbox = ended.sandbox;
            if (sandbox == null || sandbox.isEmpty()) return;
            for (Job other : jobs.values()) {
                if (other != ended && sandbox.equals(other.sandbox) && !other.released) return;
            }
            launcher.release(sandbox);
        } catch (RuntimeException e) {
            System.err.println("[vcc-workbench] couldn't release sandbox " + ended.sandbox + ": " + e.getMessage());
        } finally {
            ended.released = true;
            notifyAll();
        }
    }

    private void pump(Job job) {
        try {
            pumpOutput(job);
        } finally {
            // Whatever happened while reading, the job's handles are released and anything left in it ends.
            try {
                job.process().close();
            } catch (IOException | RuntimeException ignored) {
                // already closed
            }
            try {
                if (job.afterEnd != null) {
                    if (job.process().allGone()) job.afterEnd.accept(job);
                    else System.err.println("[vcc-workbench] job " + job.id() + " still had processes after it was ended, so its outputs weren't touched.");
                }
            } catch (RuntimeException e) {
                System.err.println("[vcc-workbench] after job " + job.id() + ": " + e);
            } finally {
                releaseIfIdle(job);
            }
        }
    }

    private void pumpOutput(Job job) {
        // Lines of at most Redactor.MAX_LINE characters, redacted before they touch the disk, up to maxLogBytes.
        try (java.io.Reader in = new InputStreamReader(job.process().output(), StandardCharsets.UTF_8);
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
            while (!job.process().waitFor(Duration.ofSeconds(1))) { /* output closed early; keep waiting for the exit */ }
            int code = job.process().exitCode();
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

    public void minFreeBytes(long bytes) {
        minFreeBytes = bytes;
    }

    /** Free space on the workspace drive; 0 if it can't be read. */
    public long freeBytes() {
        try {
            Path p = jobsDir.toAbsolutePath();
            while (p != null && !Files.exists(p)) p = p.getParent(); // the logs folder may not exist yet; its drive does
            if (p == null) return 0;
            return Files.getFileStore(p).getUsableSpace();
        } catch (IOException e) {
            return 0; // can't tell how much space is left: treat it as full, so no job starts or keeps running (fails closed)
        }
    }

    /**
     * Disk limits, checked by the helper every few seconds (Windows has no per-folder quota without admin rights):
     * a job whose writable folders grow past its limit is stopped, and when the drive gets nearly full every job
     * is stopped. A job can overshoot by what it writes between two checks.
     */
    void diskTick() {
        try {
            if (freeBytes() < minFreeBytes && jobs.values().stream().anyMatch(j -> j.state() == Job.State.RUNNING)) {
                killAll(Job.State.DISK_LIMIT, "less than " + Backups.mb(minFreeBytes) + " free on the workspace drive");
                return;
            }
            for (Job j : jobs.values()) {
                if (j.state() != Job.State.RUNNING) continue;
                long used = sizeUpTo(j.writable, j.diskLimitBytes + 1);
                j.diskUsedBytes = used;
                if (used > j.diskLimitBytes) {
                    if (used == Long.MAX_VALUE) System.err.println("[vcc-workbench] job " + j.id() + ": a folder it can write became unreadable to the helper, so its disk use can't be checked; stopping it.");
                    kill(j, Job.State.DISK_LIMIT);
                    JsonObject d = new JsonObject();
                    d.addProperty("id", j.id());
                    d.addProperty("usedMb", used / (1024 * 1024));
                    log.event("disk_limit", d);
                }
            }
        } catch (RuntimeException e) {
            System.err.println("[vcc-workbench] disk watcher: " + e);
        }
    }

    /** Total size of the folders, without following links, stopping once it passes {@code stopAt}. */
    /** Every file and folder counts at least one 4 KB cluster, so millions of empty files can't dodge the limit. */
    static final long MIN_ENTRY_BYTES = 4096;

    /**
     * Bytes used under the folders, counted up to {@code stopAt}. Fails closed: a folder or file the helper can't
     * read (a sandbox could lock the helper out of its own files) returns Long.MAX_VALUE, which is over any limit.
     * Only a file that disappears during the count is skipped. Not counted: NTFS alternate data streams; the 2 GB
     * free-space floor still stops every job if those fill the drive.
     */
    /** For the Windows tests in another package. */
    public static long sizeUpToForTests(List<Path> folders, long stopAt) {
        return sizeUpTo(folders, stopAt);
    }

    static long sizeUpTo(List<Path> folders, long stopAt) {
        long[] total = {0};
        boolean[] unreadable = {false};
        for (Path f : folders) {
            if (total[0] > stopAt || !dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(f)) continue;
            try {
                Files.walkFileTree(f, new java.nio.file.SimpleFileVisitor<>() {
                    @Override public java.nio.file.FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes a) {
                        total[0] += MIN_ENTRY_BYTES;
                        // A junction or link: count the entry, never walk into it (its target is either another granted
                        // folder, counted there, or somewhere the sandbox can't write).
                        if (a.isSymbolicLink() || a.isOther()) return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                        return total[0] > stopAt ? java.nio.file.FileVisitResult.TERMINATE : java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes a) {
                        total[0] += Math.max(MIN_ENTRY_BYTES, (a.size() + MIN_ENTRY_BYTES - 1) / MIN_ENTRY_BYTES * MIN_ENTRY_BYTES);
                        return total[0] > stopAt ? java.nio.file.FileVisitResult.TERMINATE : java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException e) {
                        if (e instanceof java.nio.file.NoSuchFileException) return java.nio.file.FileVisitResult.CONTINUE;
                        unreadable[0] = true;
                        return java.nio.file.FileVisitResult.TERMINATE;
                    }

                    @Override public java.nio.file.FileVisitResult postVisitDirectory(Path dir, IOException e) {
                        if (e != null && !(e instanceof java.nio.file.NoSuchFileException)) {
                            unreadable[0] = true;
                            return java.nio.file.FileVisitResult.TERMINATE;
                        }
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
            } catch (java.nio.file.NoSuchFileException ignored) {
                // the folder went away
            } catch (IOException e) {
                unreadable[0] = true;
            }
            if (unreadable[0]) return Long.MAX_VALUE;
        }
        return total[0];
    }

    /** Keeps job logs bounded: at most MAX_JOB_LOGS files and MAX_JOB_LOGS_BYTES together, oldest deleted first. */
    void pruneJobLogs() {
        try {
            if (!Files.isDirectory(jobsDir)) return;
            List<Path> logs;
            try (var s = Files.list(jobsDir)) {
                logs = new java.util.ArrayList<>(s.filter(f -> f.getFileName().toString().endsWith(".log")).toList());
            }
            logs.sort(java.util.Comparator.comparing(f -> {
                try {
                    return Files.getLastModifiedTime(f).toMillis();
                } catch (IOException e) {
                    return 0L;
                }
            }));
            long total = 0;
            for (Path f : logs) total += Files.size(f);
            int count = logs.size();
            for (Path f : logs) {
                if (count <= MAX_JOB_LOGS && total <= MAX_JOB_LOGS_BYTES) break;
                long size = Files.size(f);
                Files.deleteIfExists(f);
                total -= size;
                count--;
            }
        } catch (IOException e) {
            System.err.println("[vcc-workbench] couldn't prune job logs: " + e.getMessage());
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
        j.process().kill();
        try {
            j.process().waitFor(Duration.ofSeconds(5));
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
        disk.shutdownNow();
        for (Job j : jobs.values()) if (j.state() == Job.State.RUNNING) kill(j, Job.State.STOPPED);
        long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        try { // let a finished build's outputs finish copying and sandboxes clean up, within 10 s in all
            for (Job j : jobs.values()) awaitReleased(j, Duration.ofNanos(Math.max(0, end - System.nanoTime())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
