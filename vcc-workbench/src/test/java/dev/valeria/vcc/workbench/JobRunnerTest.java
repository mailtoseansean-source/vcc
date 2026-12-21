package dev.valeria.vcc.workbench;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class JobRunnerTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private JobRunner runner;

    private JobRunner runner() {
        Path root = tmp.getRoot().toPath();
        runner = new JobRunner(root.resolve("logs"), new StopSwitch(root), new WorkbenchLog(root.resolve("logs"), Clock.systemUTC()));
        return runner;
    }

    @After public void close() {
        if (runner != null) runner.close();
    }

    @Test public void capturesOutputToTheJobLog() throws Exception {
        Job j = runner().start("test", List.of("sh", "-c", "echo hello; echo password=pw9 1>&2; exit 3"),
                tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(20));
        assertEquals(Job.State.FAILED, j.waitFor(Duration.ofSeconds(10)));
        assertEquals(Integer.valueOf(3), j.exitCode());
        String log = Files.readString(tmp.getRoot().toPath().resolve("logs/jobs/" + j.id() + ".log"));
        assertTrue(log.contains("hello"));
        assertFalse("job log file must be redacted", log.contains("pw9"));
        assertTrue(j.tail(10).contains("hello"));
        assertFalse("tail must be redacted", j.tail(10).contains("pw9"));
    }

    @Test(timeout = 60000) public void hugeOutputWithoutNewlinesIsCappedAndTailStaysCheap() throws Exception {
        Path root = tmp.getRoot().toPath();
        runner = new JobRunner(root.resolve("logs"), new StopSwitch(root), new WorkbenchLog(root.resolve("logs"), Clock.systemUTC()), 1_000_000);
        Job j = runner.start("test", List.of("sh", "-c", "yes 'hello world ' | head -c 8000000 | tr -d '\\n'; echo; echo the-end"),
                root, Map.of(), Duration.ofSeconds(50));
        assertEquals(Job.State.DONE, j.waitFor(Duration.ofSeconds(50)));
        long size = Files.size(j.log());
        assertTrue("log is " + size, size < 1_200_000);
        assertTrue(Files.readString(j.log()).contains("[log cut"));
        assertTrue(j.tail(5).length() <= 8_100);
    }

    @Test public void stopIsLoggedOnceNotEverySecond() throws Exception {
        JobRunner r = runner();
        r.start("test", List.of("sh", "-c", "sleep 60"), tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(60));
        new StopSwitch(tmp.getRoot().toPath()).turnOn("test");
        Thread.sleep(4500);
        String day;
        try (var s = Files.list(tmp.getRoot().toPath().resolve("logs"))) {
            day = s.filter(f -> f.toString().endsWith(".jsonl")).map(f -> { try { return Files.readString(f); } catch (Exception e) { return ""; } }).reduce("", String::concat);
        }
        assertEquals(day, 1, day.split("kill_all", -1).length - 1);
    }

    @Test public void consoleJobsAcceptInputLines() throws Exception {
        Job j = runner().startConsole("server", List.of("sh", "-c", "read a; echo got $a; read b; echo got $b"),
                tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(20));
        j.send("list");
        j.send("stop");
        assertEquals(Job.State.DONE, j.waitFor(Duration.ofSeconds(10)));
        assertTrue(j.tail(5), j.tail(5).contains("got list"));
        assertTrue(j.tail(5), j.tail(5).contains("got stop"));
    }

    @Test(expected = java.io.IOException.class) public void buildJobsHaveNoConsole() throws Exception {
        Job j = runner().start("test", List.of("sh", "-c", "sleep 2"), tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(20));
        j.send("hi");
    }

    @Test public void diskLimitStopsAJobThatWritesTooMuch() throws Exception {
        long before = JobRunner.diskEverySeconds;
        JobRunner.diskEverySeconds = 1;
        try (JobRunner r = runner()) {
            java.nio.file.Path dir = tmp.newFolder("disk").toPath();
            Job j = r.start("test", new dev.valeria.vcc.workbench.sandbox.LaunchSpec(List.of("sh", "-c", "head -c 40000000 /dev/zero > big.bin; sleep 30"), dir, Map.of(),
                    new dev.valeria.vcc.workbench.sandbox.Limits(1024, 100, 8, 16), "vcc.test", List.of(dir), List.of(), false), Duration.ofSeconds(60));
            assertEquals(Job.State.DISK_LIMIT, j.waitFor(Duration.ofSeconds(20)));
        } finally {
            JobRunner.diskEverySeconds = before;
        }
    }

    @Test public void oldJobLogsArePrunedToTheCap() throws Exception {
        java.nio.file.Path jobs = tmp.getRoot().toPath().resolve("logs/jobs");
        java.nio.file.Files.createDirectories(jobs);
        for (int i = 0; i < JobRunner.MAX_JOB_LOGS + 20; i++) {
            java.nio.file.Path f = jobs.resolve("old-" + i + ".log");
            java.nio.file.Files.writeString(f, "x");
            java.nio.file.Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(1_000_000L + i));
        }
        try (JobRunner r = runner()) {
            try (var s = java.nio.file.Files.list(jobs)) {
                assertEquals(JobRunner.MAX_JOB_LOGS, s.count());
            }
            assertFalse(java.nio.file.Files.exists(jobs.resolve("old-0.log")));
            assertTrue(java.nio.file.Files.exists(jobs.resolve("old-" + (JobRunner.MAX_JOB_LOGS + 19) + ".log")));
        }
    }

    @Test public void successIsDone() throws Exception {
        Job j = runner().start("test", List.of("sh", "-c", "true"), tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(20));
        assertEquals(Job.State.DONE, j.waitFor(Duration.ofSeconds(10)));
    }

    @Test public void timeLimitKillsTheJobAndItsChildren() throws Exception {
        Path pidFile = tmp.getRoot().toPath().resolve("child.pid");
        Job j = runner().start("test", List.of("sh", "-c", "sleep 60 & echo $! > " + pidFile + "; wait"),
                tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(2));
        assertEquals(Job.State.TIMED_OUT, j.waitFor(Duration.ofSeconds(15)));
        long child = Long.parseLong(Files.readString(pidFile).trim());
        Thread.sleep(300);
        assertFalse("child still alive", ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test public void emergencyStopKillsRunningJobsAndRefusesNewOnes() throws Exception {
        JobRunner r = runner();
        Job j = r.start("test", List.of("sh", "-c", "sleep 60"), tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(60));
        new StopSwitch(tmp.getRoot().toPath()).turnOn("test");
        assertEquals(Job.State.STOPPED, j.waitFor(Duration.ofSeconds(5)));
        try {
            r.start("test", List.of("sh", "-c", "true"), tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(5));
            fail("started while stopped");
        } catch (WorkbenchException e) {
            assertEquals(StopSwitch.MESSAGE, e.getMessage());
        }
    }

    @Test public void cancelStopsOneJob() throws Exception {
        JobRunner r = runner();
        Job j = r.start("test", List.of("sh", "-c", "sleep 60"), tmp.getRoot().toPath(), Map.of(), Duration.ofSeconds(60));
        r.cancel(j.id());
        assertEquals(Job.State.CANCELLED, j.waitFor(Duration.ofSeconds(5)));
        assertEquals(j, r.get(j.id()).orElseThrow());
        String day = Files.list(tmp.getRoot().toPath().resolve("logs")).filter(f -> f.toString().endsWith(".jsonl"))
                .findFirst().map(f -> { try { return Files.readString(f); } catch (Exception e) { return ""; } }).orElse("");
        assertTrue(day, day.contains("\"state\":\"CANCELLED\""));
    }
}
