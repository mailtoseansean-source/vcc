package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * The helper writes into folders a sandbox can change. Before it does, no folder between {@code base} and the
 * target may be a symbolic link or a junction, so a sandbox can't redirect the helper's write somewhere else.
 */
public final class Links {
    private Links() {}

    /**
     * True for a symbolic link, a junction or any other reparse point. On Windows Java reports a junction as a
     * directory (isDirectory) that is also "other", so checking isSymbolicLink alone misses junctions.
     */
    public static boolean isLinkLike(Path p) {
        try {
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return a.isSymbolicLink() || a.isOther();
        } catch (IOException e) {
            return false; // gone
        }
    }

    /** True for a real folder: not a link, not a junction. */
    public static boolean isPlainDir(Path p) {
        try {
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return a.isDirectory() && !a.isSymbolicLink() && !a.isOther();
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Deletes a folder tree without ever entering a link or junction: a link inside is deleted itself (Windows
     * removes just the junction, never what it points to).
     */
    public static void deleteTree(Path p) throws IOException {
        if (isPlainDir(p)) {
            try (var s = Files.list(p)) {
                for (Path c : s.toList()) deleteTree(c);
            }
        }
        try {
            Files.deleteIfExists(p);
        } catch (java.nio.file.AccessDeniedException e) {
            // Windows won't delete a read-only file (git marks its objects read-only).
            var dos = Files.getFileAttributeView(p, java.nio.file.attribute.DosFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            if (dos == null || isLinkLike(p) || !dos.readAttributes().isReadOnly()) throw e;
            dos.setReadOnly(false);
            Files.deleteIfExists(p);
        }
    }

    /** Regular files under root, at most maxDepth deep, never entering a link or junction. */
    public static java.util.List<Path> plainFiles(Path root, int maxDepth) throws IOException {
        java.util.List<Path> out = new java.util.ArrayList<>();
        if (!isPlainDir(root)) return out;
        Files.walkFileTree(root, java.util.Set.of(), maxDepth, new java.nio.file.SimpleFileVisitor<>() {
            @Override public java.nio.file.FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                return a.isSymbolicLink() || a.isOther() ? java.nio.file.FileVisitResult.SKIP_SUBTREE : java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override public java.nio.file.FileVisitResult visitFile(Path file, BasicFileAttributes a) {
                if (a.isRegularFile() && !a.isOther()) out.add(file);
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException e) {
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
        return out;
    }

    public static void requireNone(Path base, Path target) throws WorkbenchException, IOException {
        Path b = base.toAbsolutePath().normalize(), t = target.toAbsolutePath().normalize();
        if (!t.startsWith(b)) throw new WorkbenchException(t + " is outside " + b + ".");
        Path cur = b;
        check(cur);
        for (Path part : b.relativize(t)) {
            cur = cur.resolve(part);
            check(cur);
        }
    }

    private static void check(Path p) throws WorkbenchException, IOException {
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return;
        BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (a.isSymbolicLink() || a.isOther()) {
            throw new WorkbenchException(p + " is a link or junction, so the helper won't write through it.");
        }
    }
}
