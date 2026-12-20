package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

/** Emergency stop: on while a file named STOP sits in the VCC folder. Sean deletes it to resume. */
public final class StopSwitch {
    public static final String MESSAGE = "Emergency stop is on. Delete VCC\\STOP to resume.";
    private final Path file;

    public StopSwitch(Path root) {
        this.file = root.resolve("STOP");
    }

    public boolean isOn() {
        return Files.exists(file);
    }

    public Optional<String> blockReason() {
        return isOn() ? Optional.of(MESSAGE) : Optional.empty();
    }

    public void turnOn(String reason) throws IOException {
        Files.writeString(file, "Emergency stop " + Instant.now() + "\r\n" + (reason == null ? "" : reason) + "\r\n"
                + "Delete this file to let the VCC workbench run jobs again.\r\n");
    }
}
