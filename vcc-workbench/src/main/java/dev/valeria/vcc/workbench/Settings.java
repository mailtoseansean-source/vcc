package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Properties;

/** Numbers Sean can change in VCC\workbench.properties (read when the helper starts). Sandboxed jobs can't write that file. */
public record Settings(int projectBackups, int serverBackups, long capBytes, long minFreeBytes) {
    public static final String FILE = "workbench.properties";
    private static final long GB = 1L << 30;
    public static final Settings DEFAULTS = new Settings(5, 3, 20 * GB, 10 * GB);

    /** Reads the file, writing it with the defaults first if it doesn't exist. A missing or bad value uses its default. */
    public static Settings load(Path root) throws IOException {
        Path f = root.resolve(FILE);
        if (!Files.exists(f, LinkOption.NOFOLLOW_LINKS)) {
            Files.writeString(f, """
                    # VCC workbench settings. Restart Claude after changing them.
                    # Backups kept for each project (and for the shared assets), and for each test server. Pinned backups are extra.
                    backup.projects=5
                    backup.servers=3
                    # Most space all backups together may use, in GB.
                    backup.cap.gb=20
                    # Jobs stop, and none start, when the drive has less free space than this, in GB.
                    disk.floor.gb=10
                    """, StandardCharsets.UTF_8);
        }
        Properties p = new Properties();
        try (var r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException e) {
            System.err.println("[vcc-workbench] " + f + " can't be read, using the defaults: " + e.getMessage());
            return DEFAULTS;
        }
        return new Settings((int) number(p, "backup.projects", 5, 1, 100), (int) number(p, "backup.servers", 3, 1, 100),
                number(p, "backup.cap.gb", 20, 1, 2000) * GB, number(p, "disk.floor.gb", 10, 2, 1000) * GB);
    }

    private static long number(Properties p, String key, long standard, long min, long max) {
        String v = p.getProperty(key, "").trim();
        try {
            long n = v.isEmpty() ? standard : Long.parseLong(v);
            if (n >= min && n <= max) return n;
        } catch (NumberFormatException ignored) {
            // reported below
        }
        System.err.println("[vcc-workbench] " + FILE + ": " + key + "=" + v + " must be " + min + " to " + max + "; using " + standard + ".");
        return standard;
    }
}
