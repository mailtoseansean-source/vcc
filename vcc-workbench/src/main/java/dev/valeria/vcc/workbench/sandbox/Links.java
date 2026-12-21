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
