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

    /** A day's log stops growing here (one note is written when it does); files older than 30 days are deleted. */
    static final long MAX_DAY_BYTES = 50L * 1024 * 1024;
    static final int KEEP_DAYS = 30;
    private LocalDate pruned;

    public synchronized void event(String kind, JsonObject details) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, clock.getZone());
        if (!today.equals(pruned)) {
            prune(today);
            pruned = today;
        }
        Path file = dir.resolve("workbench-" + today + ".jsonl");
        try {
            if (Files.exists(file) && Files.size(file) >= MAX_DAY_BYTES) {
                if (Files.size(file) < MAX_DAY_BYTES + 200) {
                    Files.writeString(file, "{\"kind\":\"log_full\",\"details\":{\"note\":\"today's log reached its size limit; later events are dropped\"}}\n",
                            StandardCharsets.UTF_8, StandardOpenOption.APPEND);
                }
                return;
            }
        } catch (IOException ignored) {
            // fall through and try to write
        }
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

    private void prune(LocalDate today) {
        try (var s = Files.list(dir)) {
            for (Path f : s.toList()) {
                String n = f.getFileName().toString();
                if (!n.matches("workbench-\\d{4}-\\d{2}-\\d{2}\\.jsonl")) continue;
                LocalDate d = LocalDate.parse(n.substring(10, 20));
                if (d.isBefore(today.minusDays(KEEP_DAYS))) Files.deleteIfExists(f);
            }
        } catch (IOException | RuntimeException ignored) {
            // nothing to prune yet
        }
    }
}
