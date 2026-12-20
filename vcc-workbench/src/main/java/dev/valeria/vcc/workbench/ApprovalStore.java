package dev.valeria.vcc.workbench;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/** What Sean has allowed: for each key (a project's build, a downloaded file) the exact hash. */
public final class ApprovalStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private final JsonObject data;

    public ApprovalStore(Path file) throws IOException {
        this.file = file;
        this.data = Files.exists(file) ? JsonParser.parseString(Files.readString(file)).getAsJsonObject() : new JsonObject();
    }

    public synchronized boolean isApproved(String key, String hash) {
        return data.has(key) && hash.equals(data.getAsJsonObject(key).get("hash").getAsString());
    }

    public synchronized void approve(String key, String hash, Map<String, String> files) throws IOException {
        JsonObject e = new JsonObject();
        e.addProperty("hash", hash);
        e.add("files", GSON.toJsonTree(new TreeMap<>(files)));
        data.add(key, e);
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(data));
    }

    /** The per-file hashes from the last approval, or empty. */
    public synchronized Map<String, String> files(String key) {
        Map<String, String> out = new TreeMap<>();
        if (data.has(key) && data.getAsJsonObject(key).has("files")) {
            data.getAsJsonObject(key).getAsJsonObject("files").entrySet()
                    .forEach(e -> out.put(e.getKey(), e.getValue().getAsString()));
        }
        return out;
    }
}
