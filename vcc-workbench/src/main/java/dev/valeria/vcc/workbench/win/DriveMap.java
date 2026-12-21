package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;
import dev.valeria.vcc.workbench.sandbox.PathMapper;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static dev.valeria.vcc.workbench.win.Win32.*;

/**
 * Drive letters for the folders sandboxes use (like the old "subst" command): the VCC workspace and each JDK get a
 * letter whose root is that folder. Sandboxed Java then resolves paths without listing C:\, C:\Users or the
 * home folder. The letters exist only in Sean's logon session, need no admin, and are removed when the helper
 * stops (after a crash they go away at sign-out). Before every launch each letter is checked to still point
 * where it should; if not, nothing starts.
 */
final class DriveMap {
    private static final int DDD_RAW_TARGET_PATH = 0x1, DDD_REMOVE_DEFINITION = 0x2, DDD_EXACT_MATCH_ON_REMOVE = 0x4, DDD_NO_BROADCAST_SYSTEM = 0x8;
    private final Map<String, String> letters = new LinkedHashMap<>(); // real root (lower case) -> "V:"
    private final Map<String, String> realByKey = new LinkedHashMap<>();

    DriveMap() {
        Runtime.getRuntime().addShutdownHook(new Thread(this::removeAll, "vcc-drive-letters"));
    }

    /** A mapper covering every root, defining letters for roots that don't have one yet. */
    synchronized PathMapper mapper(Iterable<Path> roots) throws WorkbenchException {
        for (Path r : roots) {
            String real = r.toAbsolutePath().normalize().toString();
            String key = real.toLowerCase(Locale.ROOT);
            if (!letters.containsKey(key)) {
                String letter = define(real);
                letters.put(key, letter);
                realByKey.put(key, real);
            }
            verify(letters.get(key), real);
        }
        Map<String, String> m = new LinkedHashMap<>();
        letters.forEach((k, l) -> m.put(realByKey.get(k), l));
        return new PathMapper(m);
    }

    synchronized String describe() {
        StringBuilder b = new StringBuilder();
        letters.forEach((k, l) -> b.append(l).append(" = ").append(realByKey.get(k)).append("; "));
        return b.length() == 0 ? "none yet" : b.toString().strip();
    }

    private static String define(String real) throws WorkbenchException {
        for (char c = 'Z'; c >= 'M'; c--) {
            String letter = c + ":";
            if (target(letter) != null || Files.exists(Path.of(letter + "\\"))) continue;
            try (Arena a = Arena.ofConfined()) {
                MemorySegment st = a.allocate(CAPTURE);
                int ok = (int) DefineDosDeviceW.invoke(st, DDD_NO_BROADCAST_SYSTEM, wstr(a, letter), wstr(a, real));
                if (ok == 0) throw new WorkbenchException("Couldn't make drive letter " + letter + " for " + real + ": " + fail("DefineDosDeviceW", lastError(st)).getMessage());
                return letter;
            } catch (WorkbenchException e) {
                throw e;
            } catch (Throwable t) {
                throw new WorkbenchException("Couldn't make a drive letter for " + real + ": " + t);
            }
        }
        throw new WorkbenchException("No free drive letter between M: and Z: for " + real + ", so nothing was started.");
    }

    /** The letter's current target, or null if it isn't defined. */
    static String target(String letter) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment buf = a.allocate(2 * 4096L, 8);
            int n = (int) QueryDosDeviceW.invoke(st, wstr(a, letter), buf, 4096);
            return n == 0 ? null : readWstr(buf);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void verify(String letter, String real) throws WorkbenchException {
        String t = target(letter);
        String want = "\\??\\" + real;
        if (t == null || !t.equalsIgnoreCase(want)) {
            throw new WorkbenchException("Drive letter " + letter + " should point to " + real + " but points to " + t + ", so nothing was started.");
        }
    }

    private synchronized void removeAll() {
        letters.forEach((k, letter) -> {
            try (Arena a = Arena.ofConfined()) {
                int ignored = (int) DefineDosDeviceW.invoke(a.allocate(CAPTURE), DDD_REMOVE_DEFINITION | DDD_EXACT_MATCH_ON_REMOVE | DDD_NO_BROADCAST_SYSTEM,
                        wstr(a, letter), wstr(a, realByKey.get(k)));
            } catch (Throwable ignored) {
                // the letter disappears at sign-out anyway
            }
        });
        letters.clear();
    }
}
