package dev.valeria.vcc.core.edit;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.valeria.vcc.core.world.Box;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Every edit Claude made in one world, with its backup folder, in {@code <world>/vcc-backups/journal.json}. */
public final class Journal {
    public enum Status { RUNNING, DONE, CANCELLED, FAILED, UNDONE }

    public record Op(String id, String kind, String dimension, Box box, String summary, String created, Status status, int pieces) {
        Op with(Status s, int p) {
            return new Op(id, kind, dimension, box, summary, created, s, p);
        }
    }

    private final Path dir;
    private final List<Op> ops = new ArrayList<>();
    private int next = 1;

    private Journal(Path dir) {
        this.dir = dir;
    }

    public Path dir() {
        return dir;
    }

    public static Journal load(Path dir) {
        Journal j = new Journal(dir);
        Path f = dir.resolve("journal.json");
        try {
            if (Files.isRegularFile(f)) {
                JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
                j.next = root.get("next").getAsInt();
                for (var e : root.getAsJsonArray("ops")) {
                    JsonObject o = e.getAsJsonObject();
                    JsonArray b = o.getAsJsonArray("box");
                    Status st = Status.valueOf(o.get("status").getAsString());
                    if (st == Status.RUNNING) st = Status.CANCELLED; // the game stopped mid-edit; keep it undoable
                    j.ops.add(new Op(o.get("id").getAsString(), o.get("kind").getAsString(), o.get("dimension").getAsString(),
                            new Box(b.get(0).getAsInt(), b.get(1).getAsInt(), b.get(2).getAsInt(), b.get(3).getAsInt(), b.get(4).getAsInt(), b.get(5).getAsInt()),
                            o.get("summary").getAsString(), o.get("created").getAsString(), st,
                            o.get("pieces").getAsInt()));
                }
            }
        } catch (IOException | RuntimeException e) {
            j.ops.clear();
            j.next = 1;
        }
        return j;
    }

    public synchronized Op begin(String kind, String dimension, Box box, String summary) throws IOException {
        Op op = new Op("op-" + next++, kind, dimension, box, summary, Instant.now().toString(), Status.RUNNING, 0);
        ops.add(op);
        save();
        return op;
    }

    public synchronized void finish(String id, Status status, int pieces) throws IOException {
        for (int i = 0; i < ops.size(); i++) if (ops.get(i).id().equals(id)) ops.set(i, ops.get(i).with(status, pieces));
        save();
    }

    public synchronized Op get(String id) {
        for (Op o : ops) if (o.id().equals(id)) return o;
        return null;
    }

    public synchronized List<Op> list() {
        return List.copyOf(ops);
    }

    /** The newest op that changed the world and hasn't been undone. */
    public synchronized Op lastUndoable() {
        for (int i = ops.size() - 1; i >= 0; i--) {
            Status s = ops.get(i).status();
            if (s == Status.DONE || s == Status.CANCELLED || s == Status.FAILED) return ops.get(i);
        }
        return null;
    }

    public Path backupDir(String id) {
        return dir.resolve(id);
    }

    private void save() throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("next", next);
        JsonArray arr = new JsonArray();
        for (Op o : ops) {
            JsonObject j = new JsonObject();
            j.addProperty("id", o.id());
            j.addProperty("kind", o.kind());
            j.addProperty("dimension", o.dimension());
            JsonArray b = new JsonArray();
            for (int v : new int[]{o.box().minX(), o.box().minY(), o.box().minZ(), o.box().maxX(), o.box().maxY(), o.box().maxZ()}) b.add(v);
            j.add("box", b);
            j.addProperty("summary", o.summary());
            j.addProperty("created", o.created());
            j.addProperty("status", o.status().name());
            j.addProperty("pieces", o.pieces());
            arr.add(j);
        }
        root.add("ops", arr);
        Files.createDirectories(dir);
        Path tmp = dir.resolve("journal.json.tmp");
        Files.writeString(tmp, root + "\n", StandardCharsets.UTF_8);
        Files.move(tmp, dir.resolve("journal.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
