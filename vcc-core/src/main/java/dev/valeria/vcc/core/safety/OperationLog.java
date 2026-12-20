package dev.valeria.vcc.core.safety;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/** One JSON line per tool call in {@code ops-YYYY-MM-DD.jsonl}. Values under any "token" key are hidden. */
public final class OperationLog {
    private static final int MAX_OUTCOME = 2000;
    private final Path dir;
    private final Clock clock;

    public OperationLog(Path dir, Clock clock) {
        this.dir = dir;
        this.clock = clock;
    }

    public Path dir() {
        return dir;
    }

    public synchronized void append(String tool, JsonObject args, String outcome) {
        Instant now = clock.instant();
        JsonObject line = new JsonObject();
        line.addProperty("ts", now.toString());
        line.addProperty("tool", tool);
        line.add("args", redact(args == null ? new JsonObject() : args.deepCopy()));
        String o = outcome == null ? "" : outcome;
        line.addProperty("outcome", o.length() > MAX_OUTCOME ? o.substring(0, MAX_OUTCOME) + "…" : o);
        LocalDate day = LocalDate.ofInstant(now, clock.getZone());
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("ops-" + day + ".jsonl"), line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[vcc] could not write operation log: " + e.getMessage());
        }
    }

    private static JsonElement redact(JsonElement e) {
        if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            for (Map.Entry<String, JsonElement> m : o.entrySet()) {
                if (m.getKey().equalsIgnoreCase("token")) m.setValue(new com.google.gson.JsonPrimitive("***"));
                else redact(m.getValue());
            }
        } else if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) redact(x);
        }
        return e;
    }
}
