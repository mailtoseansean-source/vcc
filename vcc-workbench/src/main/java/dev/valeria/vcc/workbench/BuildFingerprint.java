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
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** SHA-256 of every file that controls what a Gradle build runs. Source files are left out. */
public final class BuildFingerprint {
    private static final Set<String> SKIP_DIRS = Set.of("build", ".gradle", ".git", ".idea", "run", "node_modules", "out");

    private BuildFingerprint() {}

    /** Relative path (with /) to SHA-256 hex, sorted. */
    public static Map<String, String> files(Path project) throws IOException {
        Map<String, String> out = new TreeMap<>();
        Files.walkFileTree(project, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                if (dir.equals(project)) return FileVisitResult.CONTINUE;
                String name = dir.getFileName().toString();
                if (SKIP_DIRS.contains(name)) return FileVisitResult.SKIP_SUBTREE;
                String rel = rel(project, dir);
                // Plain src folders hold code, not build logic; buildSrc's do.
                if (name.equals("src") && !rel.startsWith("buildSrc/")) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                String rel = rel(project, file);
                if (isBuildFile(rel)) out.put(rel, sha256(Files.readAllBytes(file)));
                return FileVisitResult.CONTINUE;
            }
        });
        return out;
    }

    static boolean isBuildFile(String rel) {
        String name = rel.substring(rel.lastIndexOf('/') + 1);
        return rel.startsWith("buildSrc/")
                || name.endsWith(".gradle") || name.endsWith(".gradle.kts")
                || name.equals("gradle.properties") || name.equals("gradlew") || name.equals("gradlew.bat")
                || rel.startsWith("gradle/wrapper/")
                || (rel.startsWith("gradle/") && (name.endsWith(".toml") || name.endsWith(".properties")));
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
