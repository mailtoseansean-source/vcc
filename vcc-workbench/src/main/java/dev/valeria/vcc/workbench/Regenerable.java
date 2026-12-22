package dev.valeria.vcc.workbench;

import dev.valeria.vcc.workbench.sandbox.Links;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Which files Gradle and Paper make again by themselves: left out of backups, and what a clean build deletes. */
final class Regenerable {
    private static final Set<String> BUILD_STATE = Set.of("build", ".gradle", ".kotlin");
    private static final Set<String> DEV_RUN = Set.of("logs", "crash-reports", "libraries", "versions", "cache", ".cache", ".fabric");
    private static final Set<String> SERVER = Set.of("cache", "libraries", "versions", "logs", "crash-reports", "debug", "bundler");

    private Regenerable() {}

    /**
     * True for a Gradle output or cache folder: directly inside a module (a folder with a Gradle script) or buildSrc.
     * A package called "build" somewhere under src is source, never output.
     */
    static boolean buildState(Path project, Path dir) {
        return BUILD_STATE.contains(name(dir)) && inModule(project, dir);
    }

    static boolean inProject(Path project, Path dir) {
        if (Files.isRegularFile(dir)) return false; // a script called "build" is source
        if (buildState(project, dir) || (name(dir).equals("out") && inModule(project, dir))) return true;
        if (name(dir).equals("node_modules")) return !underSrc(project, dir);
        Path parent = dir.getParent();
        return DEV_RUN.contains(name(dir)) && !parent.equals(project) && name(parent).equals("run") && inModule(project, parent);
    }

    static boolean inServer(Path server, Path p) {
        if (p.getParent().equals(server) && SERVER.contains(name(p))) return true;
        String n = name(p);
        return n.equals(".paper-remapped") || n.equals("session.lock") || n.equals(dev.valeria.vcc.workbench.sandbox.Relay.SOCKET_NAME);
    }

    private static boolean inModule(Path project, Path dir) {
        if (underSrc(project, dir)) return false;
        Path parent = dir.getParent();
        if (parent.equals(project) || name(parent).equals("buildsrc")) return true;
        for (String s : List.of("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")) {
            if (Files.isRegularFile(parent.resolve(s))) return true;
        }
        return false;
    }

    private static boolean underSrc(Path project, Path p) {
        for (Path part : project.relativize(p.getParent())) if (name(part).equals("src")) return true;
        return false;
    }

    private static String name(Path p) {
        return p.getFileName().toString().toLowerCase(Locale.ROOT);
    }

    /** Deletes a project's build outputs and caches (never sources). Returns what it deleted, relative to the project. */
    static List<String> deleteBuildState(Path project) throws IOException {
        List<Path> found = new ArrayList<>();
        Files.walkFileTree(project, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                if (dir.equals(project)) return FileVisitResult.CONTINUE;
                if (buildState(project, dir)) {
                    found.add(dir);
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return a.isSymbolicLink() || a.isOther() ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) {
                // On Linux a link to a folder is visited as a file.
                if (a.isSymbolicLink() && buildState(project, file)) found.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        List<String> out = new ArrayList<>();
        for (Path d : found) {
            Links.deleteTree(d);
            out.add(project.relativize(d).toString().replace('\\', '/'));
        }
        return out;
    }
}
