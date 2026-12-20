package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** The VCC folder. Every path the helper touches goes through {@link #resolve}. */
public final class Workspace {
    public static final List<String> LAYOUT = List.of("plugins", "mods", "source", "models", "textures",
            "resourcepacks", "schematics", "test-servers", "downloads", "backups", "docs", "logs", "builds",
            "test-results");
    /** Folders whose direct children can be Gradle projects. */
    public static final List<String> PROJECT_PARENTS = List.of("plugins", "mods", "source");

    private final Path root;

    public Workspace(Path root) throws IOException {
        this.root = root.toRealPath();
    }

    public Path root() {
        return root;
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    public static String wrapperName() {
        return isWindows() ? "gradlew.bat" : "gradlew";
    }

    /** A path inside the root, checked after following links. Refuses absolute paths and escapes. */
    public Path resolve(String relative) throws WorkbenchException {
        if (relative == null || relative.isBlank()) return root;
        String r = relative.replace('\\', '/');
        if (r.startsWith("/") || r.matches("^[A-Za-z]:.*") || r.startsWith("//")) {
            throw new WorkbenchException("Only paths inside the VCC folder are allowed, not \"" + relative + "\".");
        }
        Path p = root.resolve(r).normalize();
        if (!p.startsWith(root)) throw outside(relative);
        try {
            // Follow links on the deepest part that exists, then check it is still inside.
            Path existing = p;
            while (existing != null && !Files.exists(existing)) existing = existing.getParent();
            if (existing == null || !existing.toRealPath().startsWith(root)) throw outside(relative);
            Path real = existing.toRealPath().resolve(existing.relativize(p)).normalize();
            if (!real.startsWith(root)) throw outside(relative);
            return real;
        } catch (IOException e) {
            throw new WorkbenchException("Can't check the path \"" + relative + "\": " + e.getMessage());
        }
    }

    private static WorkbenchException outside(String relative) {
        return new WorkbenchException("\"" + relative + "\" leads outside the VCC folder, so it is refused.");
    }

    /** Creates the missing layout folders. Returns the names it created. */
    public List<String> init() throws IOException {
        List<String> made = new ArrayList<>();
        for (String name : LAYOUT) {
            Path d = root.resolve(name);
            if (!Files.isDirectory(d)) {
                Files.createDirectories(d);
                made.add(name);
            }
        }
        return made;
    }

    /** Gradle projects: direct children of plugins/, mods/ and source/ that have the wrapper script. */
    public List<Path> projects() throws IOException {
        List<Path> out = new ArrayList<>();
        for (String parent : PROJECT_PARENTS) {
            Path dir = root.resolve(parent);
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isDirectory).filter(d -> Files.isRegularFile(d.resolve(wrapperName())))
                        .sorted().forEach(out::add);
            }
        }
        return out;
    }

    /** The project folder with this name, or a refusal. */
    public Path projectDir(String name) throws WorkbenchException {
        if (name == null || !name.matches("[A-Za-z0-9._-]+") || name.equals("..") || name.equals(".")) {
            throw new WorkbenchException("Project names are folder names like \"vcc\" or \"relic-hunt\", got \"" + name + "\".");
        }
        for (String parent : PROJECT_PARENTS) {
            Path p = resolve(parent + "/" + name);
            if (Files.isDirectory(p)) {
                if (!Files.isRegularFile(p.resolve(wrapperName()))) {
                    throw new WorkbenchException("\"" + parent + "/" + name + "\" has no " + wrapperName()
                            + ", so it isn't a Gradle project the helper can build.");
                }
                return p;
            }
        }
        throw new WorkbenchException("No project called \"" + name + "\" in plugins, mods or source.");
    }
}
