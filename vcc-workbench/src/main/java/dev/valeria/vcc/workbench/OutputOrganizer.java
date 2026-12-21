package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * After a build: jars to builds/<name>/<version>-<stamp>/, test reports to test-results/<name>/<stamp>/. Never overwrites.
 * The project folder is writable by the sandboxed build, so everything read from it is untrusted: links and junctions
 * are skipped, files are opened without following links, and the amount copied is capped.
 */
public final class OutputOrganizer {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*version\\s*=\\s*([^\\s#]+)");

    static final long MAX_JAR = 256L * 1024 * 1024;
    static final long MAX_REPORT_FILE = 16L * 1024 * 1024;
    static final long MAX_TOTAL = 1024L * 1024 * 1024;
    static final int MAX_FILES = 5000;

    public record Result(Path builds, int jars, Path testResults, int reportFolders, int skipped) {}

    /** Running totals for one collect() call. */
    private static final class Budget {
        long bytes;
        int files;
        int skipped;
    }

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
        Budget budget = new Budget();
        Files.walkFileTree(project, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                if (!dir.equals(project) && (a.isSymbolicLink() || a.isOther() || !dir.toRealPath().startsWith(projectReal))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
                if (n.equals(".gradle") || n.equals(".git") || n.equals("node_modules")) return FileVisitResult.SKIP_SUBTREE;
                if (n.equals("build")) {
                    Path module = project.relativize(dir.getParent());
                    jars[0] += copyJars(project, dir.resolve("libs"), builds, since, budget);
                    for (String r : new String[]{"reports/tests", "test-results"}) {
                        Path src = dir.resolve(r);
                        if (plainDir(project, src)) {
                            copyTree(project, src, tests.resolve(module.toString().isEmpty() ? "root" : module.toString()).resolve(r), budget);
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
        return new Result(builds, jars[0], tests, reports[0], budget.skipped);
    }

    static String version(Path project) {
        try {
            Path props = project.resolve("gradle.properties");
            if (Files.exists(props, LinkOption.NOFOLLOW_LINKS)) {
                Matcher m = VERSION.matcher(dev.valeria.vcc.workbench.sandbox.SafeFiles.read(project, props));
                if (m.find() && m.group(1).matches("[A-Za-z0-9._+-]+")) return m.group(1);
            }
        } catch (IOException | WorkbenchException ignored) {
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

    /** A real folder under the project, reached with no link or junction on the way. */
    private static boolean plainDir(Path project, Path dir) {
        try {
            dev.valeria.vcc.workbench.sandbox.Links.requireNone(project, dir);
            return Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS);
        } catch (Exception e) {
            return false;
        }
    }

    /** Copies one plain file within the caps; false (and counted as skipped) if it is a link, too big, or over budget. */
    private static boolean copyOne(Path project, Path file, Path target, long maxSize, Budget b) throws IOException {
        try {
            dev.valeria.vcc.workbench.sandbox.Links.requireNone(project, file);
        } catch (Exception e) {
            b.skipped++;
            return false;
        }
        BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!a.isRegularFile() || a.size() > maxSize || b.files >= MAX_FILES || b.bytes + a.size() > MAX_TOTAL) {
            b.skipped++;
            return false;
        }
        long limit = Math.min(maxSize, MAX_TOTAL - b.bytes);
        // Written under another name first, so a copy cut short (Claude closed, disk full) never looks like a finished jar.
        Path part = target.resolveSibling(target.getFileName() + ".part");
        long copied = 0;
        try {
            try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
                 OutputStream out = Files.newOutputStream(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) {
                    copied += n;
                    if (copied > limit) break; // the file grew while being copied
                    out.write(buf, 0, n);
                }
            }
            if (copied > limit) {
                b.skipped++;
                return false;
            }
            Files.move(part, target);
        } finally {
            Files.deleteIfExists(part);
        }
        b.bytes += copied;
        b.files++;
        return true;
    }

    private static int copyJars(Path project, Path libs, Path to, Instant since, Budget b) throws IOException {
        if (!plainDir(project, libs)) return 0;
        int n = 0;
        try (Stream<Path> s = Files.list(libs)) {
            for (Path jar : s.filter(f -> f.getFileName().toString().endsWith(".jar")).toList()) {
                BasicFileAttributes a = Files.readAttributes(jar, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!a.isRegularFile()) {
                    b.skipped++;
                    continue;
                }
                // 2 s of slack for file systems that round modification times
                if (a.lastModifiedTime().toInstant().isBefore(since.minusSeconds(2))) continue;
                Path target = to.resolve(jar.getFileName().toString());
                if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS) && copyOne(project, jar, target, MAX_JAR, b)) n++;
            }
        }
        return n;
    }

    private static void copyTree(Path project, Path from, Path to, Budget b) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                if (a.isSymbolicLink() || a.isOther()) {
                    b.skipped++;
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                if (b.files >= MAX_FILES) {
                    b.skipped++;
                    return FileVisitResult.TERMINATE;
                }
                if (!a.isRegularFile()) {
                    b.skipped++;
                    return FileVisitResult.CONTINUE;
                }
                Path t = to.resolve(from.relativize(file).toString());
                if (!Files.exists(t, LinkOption.NOFOLLOW_LINKS)) copyOne(project, file, t, MAX_REPORT_FILE, b);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
