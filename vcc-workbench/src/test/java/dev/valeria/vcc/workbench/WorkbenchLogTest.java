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
}
