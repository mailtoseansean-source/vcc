package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Reads and writes the helper does inside folders a sandbox can change. Every folder on the way must be a plain
 * folder (no link or junction), and the file itself is opened without following a link (NOFOLLOW_LINKS), so a
 * link swapped in between the check and the open still can't redirect it. Reads are size-capped.
 */
public final class SafeFiles {
    public static final long MAX_READ = 4L * 1024 * 1024;

    private SafeFiles() {}

    public static String read(Path base, Path file) throws WorkbenchException, IOException {
        Links.requireNone(base, file);
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] b = in.readNBytes((int) MAX_READ + 1);
            if (b.length > MAX_READ) throw new WorkbenchException(file + " is larger than " + MAX_READ / (1024 * 1024) + " MB, so the helper won't read it.");
            return new String(b, StandardCharsets.UTF_8);
        }
    }

    public static void write(Path base, Path file, String text) throws WorkbenchException, IOException {
        Links.requireNone(base, file);
        try (OutputStream out = Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static void copy(Path source, Path base, Path target) throws WorkbenchException, IOException {
        Links.requireNone(base, target);
        if (Files.isSymbolicLink(source)) throw new WorkbenchException(source + " is a link, so it isn't copied.");
        try (InputStream in = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS);
             OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                     StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            in.transferTo(out);
        }
    }

    /**
     * Output from a build or server, made safe to show: no control characters or terminal escape codes, only
     * newlines and tabs kept. It stays untrusted text; callers label it so nobody treats it as instructions.
     */
    public static String clean(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u001b') { // skip an ANSI escape sequence
                int j = i + 1;
                if (j < s.length() && s.charAt(j) == '[') {
                    j++;
                    while (j < s.length() && (s.charAt(j) < '@' || s.charAt(j) > '~')) j++;
                }
                i = j;
                continue;
            }
            if (c == '\n' || c == '\t' || (c >= ' ' && c != 0x7f && !(c >= 0x80 && c < 0xa0) && c != '\u202e' && c != '\u202d' && c != '\u2066' && c != '\u2067' && c != '\u2068' && c != '\u2069')) {
                b.append(c);
            }
        }
        return b.toString();
    }
}
