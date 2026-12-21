package dev.valeria.vcc.workbench;

import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.Assert.*;

public class WorkbenchLogTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void writesOneRedactedLinePerEventIntoTheDaysFile() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-12-20T22:00:00Z"), ZoneId.of("America/Los_Angeles"));
        Path logs = tmp.getRoot().toPath();
        WorkbenchLog log = new WorkbenchLog(logs, clock);
        JsonObject d = new JsonObject();
        d.addProperty("command", "gradlew build -Pkey=ghp_abcdefghijklmnopqrstuvwxyz0123456789");
        log.event("gradle_run", d);
        log.event("approval", new JsonObject());
        Path file = logs.resolve("workbench-2026-12-20.jsonl");
        var lines = Files.readAllLines(file);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("\"kind\":\"gradle_run\""));
        assertFalse(lines.get(0).contains("ghp_abcdef"));
    }

    @Test public void oldDailyLogsAreDeletedAndTodaysIsCapped() throws Exception {
        java.nio.file.Path dir = tmp.newFolder("caplogs").toPath();
        java.nio.file.Files.writeString(dir.resolve("workbench-2020-01-01.jsonl"), "old\n");
        java.time.Clock clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-21T12:00:00Z"), java.time.ZoneOffset.UTC);
        java.nio.file.Path today = dir.resolve("workbench-2026-12-21.jsonl");
        java.nio.file.Files.write(today, new byte[(int) WorkbenchLog.MAX_DAY_BYTES]);
        WorkbenchLog log = new WorkbenchLog(dir, clock);
        log.event("a", new com.google.gson.JsonObject());
        log.event("b", new com.google.gson.JsonObject());
        assertFalse(java.nio.file.Files.exists(dir.resolve("workbench-2020-01-01.jsonl")));
        long size = java.nio.file.Files.size(today);
        assertTrue(size < WorkbenchLog.MAX_DAY_BYTES + 300);
        assertTrue(java.nio.file.Files.readString(today).contains("log_full"));
    }
}
