package dev.valeria.vcc.workbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.tools.ToolRegistry;
import dev.valeria.vcc.core.tools.ToolResult;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.Assert.*;

public class WorkbenchToolsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private Path root;
    private JobRunner runner;
    private ToolRegistry registry;
    private final List<String> asked = new ArrayList<>();
    private boolean answer = true;

    @Before public void setUp() throws Exception {
        root = tmp.getRoot().toPath().toRealPath();
        Workspace ws = new Workspace(root);
        ws.init();
        StopSwitch stop = new StopSwitch(root);
        WorkbenchLog log = new WorkbenchLog(root.resolve("logs"), Clock.systemUTC());
        runner = new JobRunner(root.resolve("logs"), stop, log);
        Path java21 = tmp.newFolder("jdk-21").toPath();
        ApprovalStore store = new ApprovalStore(root.resolve("logs/approvals.json"));
        Approvals approvals = (title, body) -> { asked.add(title + "\n" + body); return answer; };
        registry = new ToolRegistry();
        new WorkbenchTools(ws, stop, runner, log, store, approvals, () -> Optional.of(java21), Clock.systemUTC(),
                Duration.ofSeconds(20)).register(registry);
    }

    @After public void tearDown() {
        runner.close();
    }

    private Path fakeProject(String name) throws Exception {
        Path p = root.resolve("mods").resolve(name);
        Files.createDirectories(p);
        Path w = p.resolve(Workspace.wrapperName());
        Files.writeString(w, "#!/bin/sh\necho \"ARGS $*\"\necho \"JAVA_HOME=$JAVA_HOME\"\nmkdir -p build/libs\necho jar > build/libs/" + name + ".jar\n");
        Files.setPosixFilePermissions(w, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(p.resolve("build.gradle"), "plugins { id 'java' }\n");
        Files.writeString(p.resolve("settings.gradle"), "rootProject.name = '" + name + "'\n");
        return p;
    }

    private static JsonObject args(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private String call(String tool, String json) throws Exception {
        ToolResult r = registry.call(tool, args(json));
        return (r.isError() ? "ERROR: " : "") + r.firstText();
    }

    @Test public void listsTheStageOneTools() {
        JsonArray list = registry.listJson();
        Set<String> names = new java.util.HashSet<>();
        list.forEach(e -> names.add(e.getAsJsonObject().get("name").getAsString()));
        assertEquals(Set.of("workbench_status", "workspace_init", "java_info", "gradle_run", "job_status",
                "job_cancel", "emergency_stop"), names);
    }

    @Test public void firstBuildAsksThenRunsWithJava21AndOrganizesOutputs() throws Exception {
        fakeProject("relic");
        String out = call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"],\"flags\":[\"--stacktrace\"]}");
        assertEquals(1, asked.size());
        assertTrue(asked.get(0).contains("build.gradle"));
        assertTrue(out, out.contains("DONE"));
        assertTrue(out, out.contains("ARGS build --stacktrace"));
        assertTrue("no daemon may outlive the job", out.contains("--no-daemon"));
        assertTrue(out, out.contains("JAVA_HOME=" + tmp.getRoot().toPath().toRealPath().resolve("jdk-21")));
        assertTrue(out, out.contains("builds"));
        try (var s = Files.walk(root.resolve("builds/relic"))) {
            assertTrue(s.anyMatch(f -> f.getFileName().toString().equals("relic.jar")));
        }
    }

    @Test public void secondBuildWithSameScriptsDoesNotAsk() throws Exception {
        fakeProject("relic");
        call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertEquals(1, asked.size());
    }

    @Test public void changedBuildScriptAsksAgainAndNamesTheFile() throws Exception {
        Path p = fakeProject("relic");
        call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        Files.writeString(p.resolve("build.gradle"), "plugins { id 'java' }\n// changed\n");
        call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertEquals(2, asked.size());
        assertTrue(asked.get(1).contains("Changed since you last allowed it: build.gradle"));
    }

    @Test public void deniedBuildDoesNotRun() throws Exception {
        fakeProject("relic");
        answer = false;
        String out = call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertTrue(out, out.startsWith("ERROR:"));
        assertTrue(out, out.contains("denied"));
        assertFalse(Files.exists(root.resolve("mods/relic/build")));
    }

    @Test public void refusesBadTasksAndFlags() throws Exception {
        fakeProject("relic");
        assertTrue(call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build;del x\"]}").startsWith("ERROR:"));
        assertTrue(call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"],\"flags\":[\"--scan\"]}").startsWith("ERROR:"));
        assertTrue(call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"],\"flags\":[\"-Dorg.gradle.java.home=C:/jdk25\"]}").startsWith("ERROR:"));
        assertTrue(call("gradle_run", "{\"project\":\"relic\",\"tasks\":[]}").startsWith("ERROR:"));
        assertTrue(asked.isEmpty());
    }

    @Test public void refusesTasksThatAreReallyOptionsOrShellCharacters() throws Exception {
        fakeProject("relic");
        for (String t : new String[]{"-p", "--scan", "-g", "--project-cache-dir", "-I", "build&calc", "%PATH%", "x^y",
                "a|b", "a>b", "a\"b", "a b", "!x", "1build", ":", "a::b"}) {
            String out = call("gradle_run", "{\"project\":\"relic\",\"tasks\":[" + com.google.gson.JsonParser.parseString("\"" + t.replace("\"", "\\\"") + "\"") + "]}");
            assertTrue(t + " -> " + out, out.startsWith("ERROR:"));
        }
        assertTrue(call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\":sub:build\",\"runServer\",\"clean\"]}").contains("DONE"));
    }

    @Test public void failedBuildDoesNotFileOldJars() throws Exception {
        Path p = fakeProject("relic");
        Files.createDirectories(p.resolve("build/libs"));
        Files.writeString(p.resolve("build/libs/old.jar"), "old");
        Files.setLastModifiedTime(p.resolve("build/libs/old.jar"), java.nio.file.attribute.FileTime.fromMillis(0));
        Files.writeString(p.resolve(Workspace.wrapperName()), "#!/bin/sh\necho broken\nexit 1\n");
        String out = call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertTrue(out, out.contains("FAILED"));
        assertFalse(Files.exists(root.resolve("builds/relic")));
    }

    @Test public void successfulBuildFilesOnlyFreshJars() throws Exception {
        Path p = fakeProject("relic");
        Files.createDirectories(p.resolve("build/libs"));
        Files.writeString(p.resolve("build/libs/stale.jar"), "old");
        Files.setLastModifiedTime(p.resolve("build/libs/stale.jar"), java.nio.file.attribute.FileTime.fromMillis(0));
        call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        try (var s = Files.walk(root.resolve("builds/relic"))) {
            var names = s.map(f -> f.getFileName().toString()).toList();
            assertTrue(names.toString(), names.contains("relic.jar"));
            assertFalse(names.toString(), names.contains("stale.jar"));
        }
    }

    @Test public void buildsUseAGradleHomeInsideTheWorkspaceAndCapEveryJvm() throws Exception {
        Path p = fakeProject("relic");
        Files.writeString(p.resolve(Workspace.wrapperName()), "#!/bin/sh\necho \"GUH=$GRADLE_USER_HOME\"\necho \"JTO=$JAVA_TOOL_OPTIONS\"\n");
        String out = call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertTrue(out, out.contains("GUH=" + root.resolve(".gradle-home")));
        assertTrue(out, out.contains("JTO=-Xmx2g"));
    }

    @Test public void refusesProjectWithoutItsOwnSettingsFile() throws Exception {
        Path p = fakeProject("relic");
        Files.delete(p.resolve("settings.gradle"));
        String out = call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertTrue(out, out.startsWith("ERROR:") && out.contains("settings"));
    }

    @Test public void scriptsChangedWhileTheWindowWasOpenAreRefused() throws Exception {
        Path p = fakeProject("relic");
        ToolRegistry r2 = new ToolRegistry();
        Approvals sneaky = (t, b) -> {
            try { Files.writeString(p.resolve("build.gradle"), "// swapped after the check\n"); } catch (Exception e) { throw new RuntimeException(e); }
            return true;
        };
        new WorkbenchTools(new Workspace(root), new StopSwitch(root), runner, new WorkbenchLog(root.resolve("logs"), Clock.systemUTC()),
                new ApprovalStore(root.resolve("logs/a4.json")), sneaky, () -> Optional.of(root), Clock.systemUTC(), Duration.ofSeconds(5)).register(r2);
        ToolResult r = r2.call("gradle_run", args("{\"project\":\"relic\",\"tasks\":[\"build\"]}"));
        assertTrue(r.firstText(), r.isError() && r.firstText().contains("changed while"));
    }

    @Test public void approvalWindowPreviewsChangedScripts() throws Exception {
        fakeProject("relic");
        call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertTrue(asked.get(0), asked.get(0).contains("plugins { id 'java' }"));
    }

    @Test public void approvalLogKeepsAReadableFingerprint() throws Exception {
        fakeProject("relic");
        call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        try (var s = Files.list(root.resolve("logs"))) {
            String all = s.filter(f -> f.toString().endsWith(".jsonl")).map(f -> { try { return Files.readString(f); } catch (Exception e) { return ""; } }).reduce("", String::concat);
            assertTrue(all, all.matches("(?s).*\"kind\":\"approval\".*\"fingerprint\":\"[0-9a-f]{16}\".*"));
        }
    }

    @Test public void everyCallIsLogged() throws Exception {
        call("workbench_status", "{}");
        try (var s = Files.list(root.resolve("logs"))) {
            String all = s.filter(f -> f.toString().endsWith(".jsonl")).map(f -> { try { return Files.readString(f); } catch (Exception e) { return ""; } }).reduce("", String::concat);
            assertTrue(all, all.contains("\"tool\":\"workbench_status\""));
        }
    }

    @Test public void refusesWithoutJava21() throws Exception {
        fakeProject("relic");
        ToolRegistry r2 = new ToolRegistry();
        Workspace ws = new Workspace(root);
        StopSwitch stop = new StopSwitch(root);
        WorkbenchLog log = new WorkbenchLog(root.resolve("logs"), Clock.systemUTC());
        new WorkbenchTools(ws, stop, runner, log, new ApprovalStore(root.resolve("logs/a2.json")), (t, b) -> true,
                Optional::empty, Clock.systemUTC(), Duration.ofSeconds(5)).register(r2);
        ToolResult r = r2.call("gradle_run", args("{\"project\":\"relic\",\"tasks\":[\"build\"]}"));
        assertTrue(r.isError());
        assertTrue(r.firstText(), r.firstText().contains("Java 21"));
    }

    @Test public void emergencyStopBlocksBuildsButStatusStillAnswers() throws Exception {
        fakeProject("relic");
        call("emergency_stop", "{\"reason\":\"test\"}");
        assertTrue(Files.exists(root.resolve("STOP")));
        String out = call("gradle_run", "{\"project\":\"relic\",\"tasks\":[\"build\"]}");
        assertTrue(out, out.contains(StopSwitch.MESSAGE));
        String status = call("workbench_status", "{}");
        assertFalse(status.startsWith("ERROR:"));
        assertTrue(status, status.contains("Emergency stop: ON"));
    }

    @Test public void slowBuildReturnsAJobIdThatJobStatusFinishes() throws Exception {
        Path p = fakeProject("slow");
        Files.writeString(p.resolve(Workspace.wrapperName()), "#!/bin/sh\nsleep 3\nmkdir -p build/libs\necho j > build/libs/slow.jar\necho finished\n");
        ToolRegistry r2 = new ToolRegistry();
        new WorkbenchTools(new Workspace(root), new StopSwitch(root), runner,
                new WorkbenchLog(root.resolve("logs"), Clock.systemUTC()), new ApprovalStore(root.resolve("logs/a3.json")),
                (t, b) -> true, () -> Optional.of(root), Clock.systemUTC(), Duration.ofSeconds(1)).register(r2);
        String first = r2.call("gradle_run", args("{\"project\":\"slow\",\"tasks\":[\"build\"]}")).firstText();
        assertTrue(first, first.contains("still running"));
        String id = first.replaceAll("(?s).*job id ([A-Za-z0-9-]+).*", "$1");
        String done = r2.call("job_status", args("{\"id\":\"" + id + "\"}")).firstText();
        assertTrue(done, done.contains("DONE"));
        assertTrue(done, done.contains("finished"));
        assertTrue(done, done.contains("builds"));
    }

    @Test public void workspaceInitAndJavaInfoAnswer() throws Exception {
        Files.delete(root.resolve("docs"));
        assertTrue(call("workspace_init", "{}").contains("docs"));
        assertFalse(call("java_info", "{}").startsWith("ERROR:"));
    }
}
