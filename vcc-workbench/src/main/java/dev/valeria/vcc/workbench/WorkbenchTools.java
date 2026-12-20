package dev.valeria.vcc.workbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolRegistry;
import dev.valeria.vcc.core.tools.ToolResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** The stage 1 tools. Every refusal is a plain sentence; every call is logged. */
public final class WorkbenchTools {
    static final Duration BUILD_LIMIT = Duration.ofMinutes(20);
    static final Duration STATUS_WAIT = Duration.ofSeconds(45);
    static final int TAIL_LINES = 60;
    static final String GRADLE_HEAP = "-Dorg.gradle.jvmargs=-Xmx3g";
    static final String JVM_CAP = "-Xmx2g";
    /** A task path: optional leading ':', segments that start with a letter. Can never be an option or hold shell characters. */
    static final java.util.regex.Pattern TASK = java.util.regex.Pattern.compile(":?[A-Za-z][A-Za-z0-9_-]{0,63}(:[A-Za-z][A-Za-z0-9_-]{0,63}){0,8}");
    static final Set<String> FLAGS = Set.of("--stacktrace", "--info", "--offline", "--console=plain", "--no-daemon",
            "--refresh-dependencies");

    private record Build(Path project, String name) {}

    private final Workspace ws;
    private final StopSwitch stop;
    private final JobRunner runner;
    private final WorkbenchLog log;
    private final ApprovalStore approvals;
    private final Approvals ask;
    private final Supplier<Optional<Path>> java21;
    private final Clock clock;
    private final Duration firstWait;
    private final Map<String, Build> builds = new ConcurrentHashMap<>();
    private final Map<String, String> organized = new ConcurrentHashMap<>();

    public WorkbenchTools(Workspace ws, StopSwitch stop, JobRunner runner, WorkbenchLog log, ApprovalStore approvals,
                          Approvals ask, Supplier<Optional<Path>> java21, Clock clock, Duration firstWait) {
        this.ws = ws;
        this.stop = stop;
        this.runner = runner;
        this.log = log;
        this.approvals = approvals;
        this.ask = ask;
        this.java21 = java21;
        this.clock = clock;
        this.firstWait = firstWait;
    }

    public void register(ToolRegistry registry) {
        Registrar r = (def, h) -> registry.register(def, logged(def.name(), h));
        r.register(def("workbench_status", "State of the VCC workbench: workspace folder, emergency stop, Java 21, Gradle projects, running and recent jobs.", "{}", true, false), a -> status());
        r.register(def("workspace_init", "Creates any missing standard folders in the VCC workspace. Never deletes or overwrites.", "{}", false, false), a -> init());
        r.register(def("java_info", "The Java 21 the workbench uses for builds and test servers, and other JDKs it found.", "{}", true, false), a -> javaInfo());
        r.register(def("gradle_run", "Runs Gradle tasks in a project under plugins/, mods/ or source/ with Java 21. New or changed build scripts need Sean's Allow on his PC. Returns within about 50 s; long builds give a job id for job_status. Jars go to builds/, test reports to test-results/.",
                "{\"project\":{\"type\":\"string\",\"description\":\"Project folder name\"},\"tasks\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"description\":\"Gradle tasks, e.g. [\\\"build\\\"]\"},\"flags\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"description\":\"Optional: --stacktrace, --info, --offline, --console=plain, --no-daemon, --refresh-dependencies\"}}",
                false, false, "project", "tasks"), this::gradleRun);
        r.register(def("job_status", "Waits up to 45 s for a job and reports its state, the end of its output and where its outputs went.",
                "{\"id\":{\"type\":\"string\"}}", true, false, "id"), this::jobStatus);
        r.register(def("job_cancel", "Stops one running job and everything it started.", "{\"id\":{\"type\":\"string\"}}", false, true, "id"), this::jobCancel);
        r.register(def("emergency_stop", "Kills every running job and server and blocks new ones until Sean deletes VCC\\STOP.",
                "{\"reason\":{\"type\":\"string\"}}", false, true), this::emergencyStop);
    }

    private interface Registrar {
        void register(ToolDefinition def, dev.valeria.vcc.core.tools.ToolHandler h);
    }

    /** Wraps a handler so every call is logged, refused or not. */
    private dev.valeria.vcc.core.tools.ToolHandler logged(String tool, dev.valeria.vcc.core.tools.ToolHandler h) {
        return args -> {
            ToolResult result = h.call(args);
            JsonObject d = new JsonObject();
            d.addProperty("tool", tool);
            d.add("args", args);
            d.addProperty("error", result.isError());
            String text = result.firstText();
            d.addProperty("result", text.length() > 300 ? text.substring(0, 300) + "..." : text);
            log.event("call", d);
            return result;
        };
    }

    private static ToolDefinition def(String name, String description, String properties, boolean readOnly, boolean destructive, String... required) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", JsonParser.parseString(properties));
        JsonArray req = new JsonArray();
        for (String s : required) req.add(s);
        if (required.length > 0) schema.add("required", req);
        return new ToolDefinition(name, description, schema, readOnly, destructive);
    }

    private ToolResult refuse(String tool, JsonObject args, String why) {
        JsonObject d = new JsonObject();
        d.addProperty("tool", tool);
        d.add("args", args);
        d.addProperty("refused", why);
        log.event("refused", d);
        return ToolResult.error(why);
    }

    // ---- tools ----

    private ToolResult status() throws IOException {
        StringBuilder b = new StringBuilder();
        b.append("Workspace: ").append(ws.root()).append('\n');
        b.append("Emergency stop: ").append(stop.isOn() ? "ON (delete VCC\\STOP to resume)" : "off").append('\n');
        b.append("Java 21: ").append(java21.get().map(Path::toString).orElse("NOT FOUND, builds are refused")).append('\n');
        b.append("Isolation: rules only, not sandboxed (see the design's isolation limits)\n");
        List<Path> projects = ws.projects();
        b.append("Projects: ").append(projects.isEmpty() ? "none yet" : "").append('\n');
        for (Path p : projects) b.append("  ").append(ws.root().relativize(p).toString().replace('\\', '/')).append('\n');
        List<Job> jobs = runner.all();
        b.append("Jobs: ").append(jobs.isEmpty() ? "none since start" : "").append('\n');
        for (Job j : jobs.subList(Math.max(0, jobs.size() - 8), jobs.size())) {
            b.append("  ").append(j.id()).append("  ").append(j.state()).append("  ").append(j.elapsed().toSeconds()).append(" s\n");
        }
        return ToolResult.text(b.toString());
    }

    private ToolResult init() throws IOException {
        List<String> made = ws.init();
        log.event("workspace_init", obj("created", String.join(",", made)));
        return ToolResult.text(made.isEmpty() ? "All standard folders already exist." : "Created: " + String.join(", ", made));
    }

    private ToolResult javaInfo() throws IOException {
        StringBuilder b = new StringBuilder();
        Optional<Path> j = java21.get();
        b.append("Java 21 used for builds and servers: ")
                .append(j.map(p -> p + " (version " + JavaLocator.version(p).orElse("unknown") + ")").orElse("NOT FOUND")).append('\n');
        b.append("JDKs found:\n");
        for (Path dir : JavaLocator.DEFAULT_SEARCH) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.list(dir)) {
                for (Path h : s.filter(Files::isDirectory).sorted().toList()) {
                    b.append("  ").append(h).append("  ").append(JavaLocator.version(h).orElse("not a JDK")).append('\n');
                }
            }
        }
        return ToolResult.text(b.toString());
    }

    private ToolResult gradleRun(JsonObject a) throws Exception {
        if (stop.isOn()) return refuse("gradle_run", a, StopSwitch.MESSAGE);
        String name = str(a, "project");
        List<String> tasks = strings(a, "tasks");
        List<String> flags = strings(a, "flags");
        if (tasks.isEmpty() || tasks.size() > 12) return refuse("gradle_run", a, "Give 1 to 12 Gradle tasks, like [\"build\"].");
        for (String t : tasks) {
            if (!TASK.matcher(t).matches()) {
                return refuse("gradle_run", a, "\"" + t + "\" isn't a Gradle task name. Task names start with a letter and use letters, digits, '_' and '-', with ':' between projects. Options aren't allowed here.");
            }
        }
        for (String f : flags) {
            if (!FLAGS.contains(f)) return refuse("gradle_run", a, "The flag \"" + f + "\" isn't allowed. Allowed: " + new TreeSet<>(FLAGS));
        }
        Path project;
        try {
            project = ws.projectDir(name);
        } catch (WorkbenchException e) {
            return refuse("gradle_run", a, e.getMessage());
        }
        if (!BuildFingerprint.hasSettingsFile(project)) {
            return refuse("gradle_run", a, "The project has no settings.gradle of its own, so Gradle would look for one in the folders above it. Add a settings.gradle to the project first.");
        }
        Optional<Path> java = java21.get();
        if (java.isEmpty()) {
            return refuse("gradle_run", a, "No Java 21 found (looked in " + JavaLocator.DEFAULT_SEARCH
                    + "), so the build is refused instead of using another Java.");
        }
        String rel = ws.root().relativize(project).toString().replace('\\', '/');
        Path gradleHome = ws.root().resolve(".gradle-home");
        Files.createDirectories(gradleHome);
        Map<String, String> files = fingerprint(project, gradleHome);
        String hash = BuildFingerprint.hash(files);
        String key = "build:" + rel;
        if (!approvals.isApproved(key, hash)) {
            Map<String, String> before = approvals.files(key);
            String what = before.isEmpty()
                    ? "First build of this project. Build scripts that will run:\n  " + String.join("\n  ", files.keySet())
                    : "Changed since you last allowed it: " + String.join(", ", new TreeSet<>(BuildFingerprint.changed(before, files)));
            Set<String> show = before.isEmpty() ? files.keySet() : BuildFingerprint.changed(before, files);
            String body = "Claude wants to run Gradle in " + rel + ".\nTasks: " + String.join(" ", tasks) + "\n\n" + what
                    + "\n\nBuild scripts can run any code as your user. Allow only if you expect this change."
                    + preview(project, gradleHome, show);
            boolean ok = ask.ask("Allow this build?", body);
            JsonObject d = obj("key", key);
            d.addProperty("fingerprint", hash.substring(0, 16)); // short enough to stay readable in the log
            d.addProperty("allowed", ok);
            log.event("approval", d);
            if (!ok) return refuse("gradle_run", a, "Sean denied the build scripts of " + rel + " (or didn't answer in 2 minutes).");
            if (!hash.equals(BuildFingerprint.hash(fingerprint(project, gradleHome)))) {
                return refuse("gradle_run", a, "The build scripts of " + rel + " changed while the Allow window was open, so the build is refused. Run it again to see the new version.");
            }
            approvals.approve(key, hash, files);
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(project.resolve(Workspace.wrapperName()).toString());
        cmd.addAll(tasks);
        cmd.addAll(flags);
        cmd.add(GRADLE_HEAP);
        if (!flags.contains("--console=plain")) cmd.add("--console=plain");
        // A daemon would outlive the job, escaping its time limit and the emergency stop.
        if (!flags.contains("--no-daemon")) cmd.add("--no-daemon");
        Job job;
        try {
            job = runner.start("gradle", cmd, project, Map.of(
                    "JAVA_HOME", java.get().toString(),
                    "GRADLE_OPTS", "-Xmx256m",
                    "GRADLE_USER_HOME", gradleHome.toString(),
                    // Default heap cap for every JVM the build starts (test workers, compilers, game runs). A build script can still raise it.
                    "JAVA_TOOL_OPTIONS", JVM_CAP), BUILD_LIMIT);
        } catch (WorkbenchException e) {
            return refuse("gradle_run", a, e.getMessage());
        }
        builds.put(job.id(), new Build(project, name));
        job.waitFor(firstWait);
        return report(job);
    }

    private ToolResult jobStatus(JsonObject a) throws Exception {
        String id = str(a, "id");
        Optional<Job> j = runner.get(id);
        if (j.isEmpty()) return ToolResult.error("No job with id \"" + id + "\" since the workbench started.");
        j.get().waitFor(STATUS_WAIT);
        return report(j.get());
    }

    private ToolResult jobCancel(JsonObject a) {
        String id = str(a, "id");
        boolean ok = runner.cancel(id);
        log.event("job_cancel", obj("id", id));
        return ok ? ToolResult.text("Cancelled " + id + " and its process tree. (Until stage 3, a process that detached from the tree can survive.)") : ToolResult.error("No running job with id \"" + id + "\".");
    }

    private ToolResult emergencyStop(JsonObject a) throws IOException {
        String reason = a.has("reason") ? str(a, "reason") : "Claude pressed the emergency stop";
        stop.turnOn(reason);
        runner.killAll(Job.State.STOPPED, reason);
        log.event("emergency_stop", obj("reason", reason));
        return ToolResult.text("Emergency stop is on: every job's process tree was killed and new jobs are refused. Sean deletes VCC\\STOP to resume. (Until stage 3, a process that detached from a tree can survive.)");
    }

    // ---- helpers ----

    private ToolResult report(Job job) throws IOException {
        StringBuilder b = new StringBuilder();
        if (job.state() == Job.State.RUNNING) {
            b.append("Gradle is still running (").append(job.elapsed().toSeconds()).append(" s). job id ").append(job.id())
                    .append(" - call job_status with it.\n\nOutput so far:\n").append(job.tail(20));
            return ToolResult.text(b.toString());
        }
        b.append(job.state()).append(job.exitCode() == null ? "" : " (exit " + job.exitCode() + ")")
                .append(" after ").append(job.elapsed().toSeconds()).append(" s. Full log: ").append(job.log()).append('\n');
        Build build = builds.get(job.id());
        if (build != null && job.state() == Job.State.DONE) b.append(organize(job, build));
        else if (build != null) b.append("Nothing filed in builds/: only successful builds are.\n");
        b.append("\nLast lines:\n").append(job.tail(TAIL_LINES));
        ToolResult r = ToolResult.text(b.toString());
        return job.state() == Job.State.DONE ? r : ToolResult.error(b.toString());
    }

    private String organize(Job job, Build build) {
        return organized.computeIfAbsent(job.id(), id -> {
            try {
                OutputOrganizer.Result r = OutputOrganizer.collect(ws.root(), build.project(), build.name(), clock.instant(), clock.getZone(), job.started());
                String s = (r.jars() > 0 ? "Jars (" + r.jars() + "): " + r.builds() + "\n" : "No jars built.\n")
                        + (r.reportFolders() > 0 ? "Test results: " + r.testResults() + "\n" : "");
                log.event("outputs", obj("summary", s));
                return s;
            } catch (IOException e) {
                return "Couldn't copy the outputs: " + e.getMessage() + "\n";
            }
        });
    }

    private static Map<String, String> fingerprint(Path project, Path gradleHome) throws IOException {
        Map<String, String> files = new java.util.TreeMap<>(BuildFingerprint.files(project));
        files.putAll(BuildFingerprint.gradleHomeFiles(gradleHome));
        return files;
    }

    /** The first lines of up to 3 changed text files, so Sean sees what he is allowing. */
    private static String preview(Path project, Path gradleHome, Set<String> changed) {
        StringBuilder b = new StringBuilder();
        int shown = 0;
        for (String rel : new TreeSet<>(changed)) {
            if (shown == 3) {
                b.append("\n\n(").append(changed.size() - 3).append(" more changed files not shown; open the project folder to read them.)");
                break;
            }
            Path f = rel.startsWith("<gradle-home>/") ? gradleHome.resolve(rel.substring("<gradle-home>/".length())) : project.resolve(rel);
            try {
                if (!Files.isRegularFile(f) || Files.size(f) > 200_000) continue;
                List<String> lines = Files.readAllLines(f);
                b.append("\n\n--- ").append(rel).append(" (").append(lines.size()).append(" lines) ---\n");
                lines.stream().limit(15).forEach(l -> b.append(Redactor.redact(l)).append('\n'));
                if (lines.size() > 15) b.append("...\n");
                shown++;
            } catch (IOException | RuntimeException e) {
                // binary or unreadable: listed by name only
            }
        }
        return b.toString();
    }

    private static String str(JsonObject a, String key) {
        JsonElement e = a.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static List<String> strings(JsonObject a, String key) {
        List<String> out = new ArrayList<>();
        JsonElement e = a.get(key);
        if (e != null && e.isJsonArray()) e.getAsJsonArray().forEach(x -> out.add(x.isJsonPrimitive() ? x.getAsString() : x.toString()));
        return out;
    }

    private static JsonObject obj(String k, String v) {
        JsonObject o = new JsonObject();
        o.addProperty(k, v);
        return o;
    }
}
