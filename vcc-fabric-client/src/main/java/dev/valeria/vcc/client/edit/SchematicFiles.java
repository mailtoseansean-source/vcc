package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.schematic.Schematic;
import dev.valeria.vcc.core.schematic.SchematicReaders;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Schematic files Sean has: Litematica's folder, WorldEdit's folder and config/vcc/schematics. */
public final class SchematicFiles {
    public static final long MAX_BYTES = 64L * 1024 * 1024;

    private SchematicFiles() {}

    public static List<Path> folders() {
        Path game = FabricLoader.getInstance().getGameDir();
        return List.of(game.resolve("schematics"), game.resolve("config").resolve("worldedit").resolve("schematics"),
                game.resolve("config").resolve("vcc").resolve("schematics"));
    }

    static boolean isSchematic(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".litematic") || n.endsWith(".schem") || n.endsWith(".schematic") || n.endsWith(".nbt");
    }

    public static List<Path> list() throws IOException {
        List<Path> out = new ArrayList<>();
        for (Path dir : folders()) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.walk(dir, 4)) {
                s.filter(Files::isRegularFile).filter(SchematicFiles::isSchematic).sorted().forEach(out::add);
            }
        }
        return out;
    }

    /** By file name, with or without extension, or by a path relative to one of the folders. Case-insensitive. */
    public static Path find(String name) throws IOException {
        String want = name.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        List<Path> matches = new ArrayList<>();
        for (Path p : list()) {
            String file = p.getFileName().toString().toLowerCase(Locale.ROOT);
            String base = file.replaceAll("\\.[^.]+$", "");
            String rel = null;
            for (Path dir : folders()) if (p.startsWith(dir)) rel = dir.relativize(p).toString().replace('\\', '/').toLowerCase(Locale.ROOT);
            if (file.equals(want) || base.equals(want) || want.equals(rel)) matches.add(p);
        }
        if (matches.isEmpty()) throw new IOException("No schematic called " + name + ". Use list_schematics to see what's there.");
        if (matches.size() > 1) throw new IOException("Several schematics match " + name + ": " + matches + ". Give the full file name.");
        return matches.get(0);
    }

    public static Schematic load(Path p) throws IOException {
        if (Files.size(p) > MAX_BYTES) throw new IOException(p.getFileName() + " is over 64 MB");
        try (InputStream in = Files.newInputStream(p)) {
            return SchematicReaders.read(p.getFileName().toString(), in);
        }
    }
}
