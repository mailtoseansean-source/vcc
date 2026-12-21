package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

/** Emergency stop: on while a file named STOP sits in the VCC folder. Sean deletes it to resume. */
public final class StopSwitch {
    public static final String MESSAGE = "Emergency stop is on. Delete VCC\\STOP to resume.";
    private final Path root;
    private final Path file;

    public StopSwitch(Path root) {
        this.root = root;
        this.file = root.resolve("STOP");
    }

    /** A file named STOP, or STOP.something (Explorer's "New Text Document" makes STOP.txt), in any letter case. */
    public boolean isOn() {
        if (Files.exists(file)) return true;
        try (var s = Files.newDirectoryStream(root, "*")) {
            for (Path p : s) {
                String n = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (n.equals("stop") || n.startsWith("stop.")) return true;
            }
        } catch (IOException e) {
            return true; // can't check for a stop file: act as if stopped (fails closed)
        }
        return false;
    }

    public Optional<String> blockReason() {
        return isOn() ? Optional.of(MESSAGE) : Optional.empty();
    }

    public void turnOn(String reason) throws IOException {
        Files.writeString(file, "Emergency stop " + Instant.now() + "\r\n" + (reason == null ? "" : reason) + "\r\n"
                + "Delete this file to let the VCC workbench run jobs again.\r\n");
    }
}
