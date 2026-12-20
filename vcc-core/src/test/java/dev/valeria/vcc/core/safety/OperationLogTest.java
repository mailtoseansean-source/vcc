package dev.valeria.vcc.core.safety;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public class OperationLogTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void appendsJsonLinesAndRedactsTokens() throws Exception {
        RateLimiterTest.MutableClock clock = new RateLimiterTest.MutableClock();
        Path dir = tmp.getRoot().toPath().resolve("logs");
        OperationLog log = new OperationLog(dir, clock);
        JsonObject args = JsonParser.parseString("{\"command\":\"seed\",\"token\":\"SECRET123\",\"nested\":{\"Token\":\"SECRET456\"}}").getAsJsonObject();
        log.append("run_command", args, "ok: Seed: [42]");
        log.append("get_player", new JsonObject(), "ok");
        Path file = dir.resolve("ops-2026-12-20.jsonl");
        List<String> lines = Files.readAllLines(file);
        assertEquals(2, lines.size());
        JsonObject first = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertEquals("2026-12-20T12:00:00Z", first.get("ts").getAsString());
        assertEquals("run_command", first.get("tool").getAsString());
        assertEquals("seed", first.getAsJsonObject("args").get("command").getAsString());
        assertEquals("ok: Seed: [42]", first.get("outcome").getAsString());
        String all = Files.readString(file);
        assertFalse(all.contains("SECRET123"));
        assertFalse(all.contains("SECRET456"));
        assertEquals("***", first.getAsJsonObject("args").get("token").getAsString());
        assertEquals("SECRET123", args.get("token").getAsString()); // caller's object untouched
    }

    @Test
    public void longOutcomesAreTrimmed() throws Exception {
        Path dir = tmp.getRoot().toPath();
        OperationLog log = new OperationLog(dir, new RateLimiterTest.MutableClock());
        log.append("x", new JsonObject(), "a".repeat(5000));
        String line = Files.readAllLines(dir.resolve("ops-2026-12-20.jsonl")).get(0);
        assertTrue(JsonParser.parseString(line).getAsJsonObject().get("outcome").getAsString().length() <= 2001);
    }
}
