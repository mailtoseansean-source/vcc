package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** After a build: jars to builds/<name>/<version>-<stamp>/, test reports to test-results/<name>/<stamp>/. Never overwrites. */
public final class OutputOrganizer {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*version\\s*=\\s*([^\\s#]+)");

    public record Result(Path builds, int jars, Path testResults, int reportFolders) {}

    private OutputOrganizer() {}

    public static Result collect(Path root, Path project, String name, Instant when, ZoneId zone) throws IOException {
        return collect(root, project, name, when, zone, Instant.EPOCH);
    }

    /** Only jars written at or after {@code since} (the build's start) are filed, so a stale jar is never relabeled. */
    public static Result collect(Path root, Path project, String name, Instant when, ZoneId zone, Instant since) throws IOException {
        Path rootReal = root.toRealPath();
        for (String d : new String[]{"builds", "test-results"}) {
            Path p = root.resolve(d);
            Files.createDirectories(p);
            if (!p.toRealPath().startsWith(rootReal)) throw new IOException(d + " points outside the VCC folder; not writing there.");
        }
        Path projectReal = project.toRealPath();
        String stamp = STAMP.format(when.atZone(zone));
        Path builds = fresh(root.resolve("builds").resolve(name).resolve(version(project) + "-" + stamp));
        Path tests = fresh(root.resolve("test-results").resolve(name).resolve(stamp));
        int[] jars = {0};
        int[] reports = {0};
        Files.walkFileTree(project, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                if (!dir.equals(project) && (a.isSymbolicLink() || a.isOther() || !dir.toRealPath().startsWith(projectReal))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
                if (n.equals(".gradle") || n.equals(".git") || n.equals("node_modules")) return FileVisitResult.SKIP_SUBTREE;
                if (n.equals("build")) {
                    Path module = project.relativize(dir.getParent());
                    jars[0] += copyJars(dir.resolve("libs"), builds, since);
                    for (String r : new String[]{"reports/tests", "test-results"}) {
                        Path src = dir.resolve(r);
                        if (Files.isDirectory(src)) {
                            copyTree(src, tests.resolve(module.toString().isEmpty() ? "root" : module.toString()).resolve(r));
                            reports[0]++;
                        }
                    }
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        if (jars[0] == 0) Files.deleteIfExists(builds);
        if (reports[0] == 0) Files.deleteIfExists(tests);
        return new Result(builds, jars[0], tests, reports[0]);
    }

    static String version(Path project) {
        try {
            Path props = project.resolve("gradle.properties");
            if (Files.exists(props)) {
                Matcher m = VERSION.matcher(Files.readString(props));
                if (m.find() && m.group(1).matches("[A-Za-z0-9._+-]+")) return m.group(1);
            }
        } catch (IOException ignored) {
            // fall through
        }
        return "unversioned";
    }

    /** The folder, or the same name with -2, -3 ... if it exists. Created empty. */
    private static Path fresh(Path wanted) throws IOException {
        Path p = wanted;
        for (int i = 2; Files.exists(p); i++) p = wanted.resolveSibling(wanted.getFileName() + "-" + i);
        Files.createDirectories(p);
        return p;
    }

    private static int copyJars(Path libs, Path to, Instant since) throws IOException {
        if (!Files.isDirectory(libs)) return 0;
        int n = 0;
        try (Stream<Path> s = Files.list(libs)) {
            for (Path jar : s.filter(f -> f.getFileName().toString().endsWith(".jar") && Files.isRegularFile(f)).toList()) {
                // 2 s of slack for file systems that round modification times
                if (Files.getLastModifiedTime(jar).toInstant().isBefore(since.minusSeconds(2))) continue;
                Path target = to.resolve(jar.getFileName());
                if (!Files.exists(target)) {
                    Files.copy(jar, target);
                    n++;
                }
            }
        }
        return n;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                Path t = to.resolve(from.relativize(file).toString());
                if (!Files.exists(t)) Files.copy(file, t);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
