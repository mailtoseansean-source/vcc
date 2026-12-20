package dev.valeria.vcc.workbench;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;

/** One JSON line per event in logs/workbench-YYYY-MM-DD.jsonl, redacted before writing. */
public final class WorkbenchLog {
    private final Path dir;
    private final Clock clock;

    public WorkbenchLog(Path dir, Clock clock) {
        this.dir = dir;
        this.clock = clock;
    }

    public synchronized void event(String kind, JsonObject details) {
        Instant now = clock.instant();
        JsonObject line = new JsonObject();
        line.addProperty("ts", now.toString());
        line.addProperty("kind", kind);
        line.add("details", Redactor.redact(details == null ? new JsonObject() : details));
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("workbench-" + LocalDate.ofInstant(now, clock.getZone()) + ".jsonl"),
                    line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[vcc-workbench] could not write the log: " + e.getMessage());
        }
    }
}
