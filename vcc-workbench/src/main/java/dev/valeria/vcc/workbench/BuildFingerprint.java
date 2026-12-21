package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * SHA-256 of every file that controls what a Gradle build runs: build scripts in any letter case, applied scripts,
 * the wrapper, version catalogs, buildSrc and included builds (their code too). Ordinary source code is left out.
 */
public final class BuildFingerprint {
    private static final Set<String> SKIP_DIRS = Set.of("build", ".gradle", ".git", ".idea", "node_modules", ".gradle-home");
    private static final String[] SCRIPT_ENDINGS = {".gradle", ".gradle.kts", ".kts", ".groovy", ".toml", ".bat", ".cmd", ".sh", ".ps1"};

    private BuildFingerprint() {}

    /** Relative path (with /) to SHA-256 hex, sorted. */
    public static Map<String, String> files(Path project) throws IOException {
        Path projectReal = project.toRealPath();
        Set<Path> included = includedBuilds(project);
        Map<String, String> out = new TreeMap<>();
        Files.walkFileTree(project, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                if (dir.equals(project)) return FileVisitResult.CONTINUE;
                String name = lower(dir.getFileName().toString());
                if (SKIP_DIRS.contains(name)) return FileVisitResult.SKIP_SUBTREE;
                // Never follow a link or junction, and never skip one silently: Gradle would follow it (a buildSrc
                // that points at build\\x, say) and run code nobody was shown.
                if (a.isSymbolicLink() || a.isOther() || !dir.toRealPath().startsWith(projectReal)) throw linked(project, dir);
                if (name.equals("src") && !isBuildLogic(project, dir.getParent(), included)) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                if (a.isSymbolicLink() || a.isOther()) throw linked(project, file);
                if (!a.isRegularFile()) return FileVisitResult.CONTINUE;
                String rel = rel(project, file);
                if (isBuildFile(rel) || insideBuildLogicSource(project, file, included)) out.put(rel, sha256(file));
                return FileVisitResult.CONTINUE;
            }
        });
        return out;
    }

    private static IOException linked(Path base, Path p) {
        return new IOException(rel(base, p) + " is a link or junction, so it could hide build code. Remove it or replace it with the real files.");
    }

    /** init.d scripts, init.gradle(.kts) and gradle.properties of a Gradle user home, keyed "<gradle-home>/...". */
    public static Map<String, String> gradleHomeFiles(Path home) throws IOException {
        Map<String, String> out = new TreeMap<>();
        if (!Files.isDirectory(home)) return out;
        try (var s = Files.list(home)) {
            for (Path f : s.toList()) {
                String n = lower(f.getFileName().toString());
                if ((n.equals("init.d") || n.startsWith("init.gradle") || n.equals("gradle.properties")) && dev.valeria.vcc.workbench.sandbox.Links.isLinkLike(f)) throw linked(home, f);
                if (Files.isRegularFile(f, java.nio.file.LinkOption.NOFOLLOW_LINKS) && (n.equals("gradle.properties") || n.equals("init.gradle") || n.equals("init.gradle.kts"))) {
                    out.put("<gradle-home>/" + f.getFileName(), sha256(f));
                }
            }
        }
        Path init = home.resolve("init.d");
        if (Files.isDirectory(init, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            Files.walkFileTree(init, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                    if (a.isSymbolicLink() || a.isOther()) throw linked(home, dir);
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                    if (a.isSymbolicLink() || a.isOther()) throw linked(home, file);
                    if (a.isRegularFile()) out.put("<gradle-home>/" + rel(home, file), sha256(file));
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return out;
    }

    /** True when the folder has its own settings.gradle or settings.gradle.kts, in any letter case. */
    public static boolean hasSettingsFile(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return false;
        try (var s = Files.list(dir)) {
            return s.anyMatch(f -> {
                String n = lower(f.getFileName().toString());
                return Files.isRegularFile(f) && (n.equals("settings.gradle") || n.equals("settings.gradle.kts"));
            });
        }
    }

    static boolean isBuildFile(String rel) {
        String lowerRel = lower(rel);
        String name = lowerRel.substring(lowerRel.lastIndexOf('/') + 1);
        if (name.equals("gradlew") || name.equals("gradle.properties")) return true;
        if (lowerRel.startsWith("gradle/")) return true; // wrapper jar and properties, catalogs, applied scripts
        for (String e : SCRIPT_ENDINGS) if (name.endsWith(e)) return true;
        return false;
    }

    private static final java.util.regex.Pattern INCLUDE_BUILD =
            java.util.regex.Pattern.compile("includeBuild\\s{0,8}+\\(?\\s{0,8}+[\"']([^\"'\\r\\n]{1,256}+)[\"']");

    /** Folders named by includeBuild(...) in any settings file of the project, as real paths inside it. */
    static Set<Path> includedBuilds(Path project) throws IOException {
        Set<Path> out = new HashSet<>();
        Path real = project.toRealPath();
        {
            for (Path f : dev.valeria.vcc.workbench.sandbox.Links.plainFiles(project, 3)) {
                String n = lower(f.getFileName().toString());
                if (!n.equals("settings.gradle") && !n.equals("settings.gradle.kts")) continue;
                if (Files.isSymbolicLink(f) || Files.size(f) > 1_000_000) continue;
                java.util.regex.Matcher m = INCLUDE_BUILD.matcher(new String(readCapped(f, 1_000_000), java.nio.charset.StandardCharsets.UTF_8));
                while (m.find()) {
                    Path d = f.getParent().resolve(m.group(1)).normalize();
                    if (d.startsWith(project)) out.add(d.toAbsolutePath().normalize());
                }
            }
        }
        out.removeIf(d -> !d.startsWith(project.toAbsolutePath().normalize()) && !d.startsWith(real));
        return out;
    }

    /** buildSrc, a folder named by includeBuild, or a folder below the project root with its own settings file. */
    private static boolean isBuildLogic(Path project, Path dir, Set<Path> included) throws IOException {
        for (Path d = dir; d != null && d.startsWith(project) && !d.equals(project); d = d.getParent()) {
            if (lower(d.getFileName().toString()).equals("buildsrc") || hasSettingsFile(d)
                    || included.contains(d.toAbsolutePath().normalize())) return true;
        }
        return false;
    }

    private static boolean insideBuildLogicSource(Path project, Path file, Set<Path> included) throws IOException {
        for (Path d = file.getParent(); d != null && d.startsWith(project) && !d.equals(project); d = d.getParent()) {
            if (lower(d.getFileName().toString()).equals("src")) return isBuildLogic(project, d.getParent(), included);
        }
        return false;
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    public static String hash(Map<String, String> files) {
        StringBuilder b = new StringBuilder();
        files.forEach((k, v) -> b.append(k).append('\0').append(v).append('\n'));
        return sha256(b.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Files added, removed or changed between two fingerprints. */
    public static Set<String> changed(Map<String, String> before, Map<String, String> after) {
        Set<String> out = new HashSet<>();
        for (var e : after.entrySet()) if (!e.getValue().equals(before.get(e.getKey()))) out.add(e.getKey());
        for (String k : before.keySet()) if (!after.containsKey(k)) out.add(k);
        return out;
    }

    private static byte[] readCapped(Path f, int max) throws IOException {
        try (java.io.InputStream in = Files.newInputStream(f, java.nio.file.StandardOpenOption.READ, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return in.readNBytes(max);
        }
    }

    /** Most bytes hashed from one file (1 GB); a bigger file is refused rather than read without end. */
    static final long MAX_HASH_BYTES = 1L << 30;

    /**
     * SHA-256 of a file, streamed (no file is held in memory), opened without following a link, and capped.
     * These files are in folders the sandboxed build can change, so they are untrusted.
     */
    public static String sha256(Path file) throws IOException {
        try (java.io.InputStream in = Files.newInputStream(file, java.nio.file.StandardOpenOption.READ, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            for (int n; (n = in.read(buf)) > 0; ) {
                total += n;
                if (total > MAX_HASH_BYTES) throw new IOException(file + " is over 1 GB, so it isn't hashed or approved.");
                md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String rel(Path root, Path p) {
        return root.relativize(p).toString().replace('\\', '/');
    }
}
