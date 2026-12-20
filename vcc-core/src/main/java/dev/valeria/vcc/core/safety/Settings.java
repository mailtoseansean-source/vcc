package dev.valeria.vcc.core.safety;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Saved settings in config/vcc/settings.json. Auto mode (no Allow/Deny prompts) is on unless Sean turns it off. */
public final class Settings {
    private final Path file;
    private volatile boolean autoApprove = true;

    private Settings(Path file) {
        this.file = file;
    }

    public static Settings load(Path file) {
        Settings s = new Settings(file);
        try {
            if (Files.isRegularFile(file)) {
                JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                if (o.has("autoApprove")) s.autoApprove = o.get("autoApprove").getAsBoolean();
            }
        } catch (IOException | RuntimeException e) {
            // unreadable: keep the defaults
        }
        return s;
    }

    public boolean autoApprove() {
        return autoApprove;
    }

    public synchronized void setAutoApprove(boolean on) throws IOException {
        autoApprove = on;
        JsonObject o = new JsonObject();
        o.addProperty("autoApprove", on);
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(file, o + "\n", StandardCharsets.UTF_8);
    }
}
