package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static dev.valeria.vcc.workbench.win.Win32.*;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * One permission entry on one folder, without touching anything underneath it: "the VCC sandbox capability may
 * list this folder's names". Java needs it on every parent of a sandbox's folders (toRealPath lists each parent).
 *
 * <p>Written with SetKernelObjectSecurity on a handle to the folder, which changes only that folder. (icacls and
 * SetNamedSecurityInfo re-walk every file below, which on C:\ takes hours.) The original permissions are saved as
 * text first, the change is read back and compared, and {@link #revoke} removes exactly the one entry again.
 */
final class ParentAcl {
    /** FILE_LIST_DIRECTORY | FILE_TRAVERSE | FILE_READ_ATTRIBUTES | SYNCHRONIZE: names and attributes, no file contents. */
    static final String MASK = "0x1000a1";

    private ParentAcl() {}

    static String ace(String capSid) {
        return "(A;;" + MASK + ";;;" + capSid + ")";
    }

    /** The folder's DACL as SDDL text, e.g. D:PAI(A;OICI;FA;;;SY)... */
    static String read(Path folder) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment h = open(a, st, folder, READ_CONTROL);
            try {
                return readH(a, st, h, folder);
            } finally {
                closeQuietly(h);
            }
        }
    }

    /** Owner and DACL of a file or folder, for {@link dev.valeria.vcc.workbench.sandbox.AdminOnly}. */
    static String readWithOwner(Path fileOrFolder) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment h = open(a, st, fileOrFolder, READ_CONTROL, true);
            try {
                return readH(a, st, h, fileOrFolder, OWNER_SECURITY_INFORMATION | DACL_SECURITY_INFORMATION);
            } finally {
                closeQuietly(h);
            }
        }
    }

    private static String readH(Arena a, MemorySegment st, MemorySegment h, Path folder) throws Throwable {
        return readH(a, st, h, folder, DACL_SECURITY_INFORMATION);
    }

    private static String readH(Arena a, MemorySegment st, MemorySegment h, Path folder, int what) throws Throwable {
        MemorySegment psd = a.allocate(ADDRESS);
        int err = (int) GetSecurityInfo.invoke(h, SE_FILE_OBJECT, what, MemorySegment.NULL, MemorySegment.NULL,
                MemorySegment.NULL, MemorySegment.NULL, psd);
        if (err != 0) throw fail("GetSecurityInfo(" + folder + ")", err);
        MemorySegment sd = psd.get(ADDRESS, 0);
        try {
            MemorySegment str = a.allocate(ADDRESS);
            if ((int) ConvertSecurityDescriptorToStringSecurityDescriptorW.invoke(st, sd, 1, what, str, MemorySegment.NULL) == 0) {
                throw fail("ConvertSecurityDescriptorToStringSecurityDescriptorW", lastError(st));
            }
            MemorySegment s = str.get(ADDRESS, 0);
            try {
                return readWstr(s);
            } finally {
                MemorySegment ignored = (MemorySegment) LocalFree.invoke(st, s);
            }
        } finally {
            MemorySegment ignored = (MemorySegment) LocalFree.invoke(st, sd);
        }
    }

    /**
     * Opens the folder itself, never what a junction or link points to (FILE_FLAG_OPEN_REPARSE_POINT), and refuses
     * anything that isn't a plain folder. Every parent is opened this way in turn, so no step of the path can
     * redirect a permission change, which matters most when this runs as administrator.
     */
    private static MemorySegment open(Arena a, MemorySegment st, Path folder, int access) throws Throwable {
        return open(a, st, folder, access, false);
    }

    private static MemorySegment open(Arena a, MemorySegment st, Path folder, int access, boolean fileToo) throws Throwable {
        MemorySegment h = (MemorySegment) CreateFileW.invoke(st, wstr(a, folder.toString()), access, FILE_SHARE_ALL, MemorySegment.NULL,
                OPEN_EXISTING, FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT, MemorySegment.NULL);
        if (h.address() == -1L || isNull(h)) throw fail("CreateFileW(" + folder + ")", lastError(st));
        MemorySegment info = a.allocate(BY_HANDLE_FILE_INFORMATION_SIZE, 4);
        if ((int) GetFileInformationByHandle.invoke(st, h, info) == 0) {
            int err = lastError(st);
            closeQuietly(h);
            throw fail("GetFileInformationByHandle(" + folder + ")", err);
        }
        int attrs = info.get(JAVA_INT, 0);
        if ((attrs & FILE_ATTRIBUTE_REPARSE_POINT) != 0 || !fileToo && (attrs & FILE_ATTRIBUTE_DIRECTORY) == 0) {
            closeQuietly(h);
            throw new dev.valeria.vcc.workbench.WorkbenchException(folder + " is a junction, link or not a plain folder, so the helper won't read or change its permissions.");
        }
        // The flag above only covers the last part of the path. Ask Windows which folder this handle really is, so a
        // folder higher up that was swapped for a junction is caught too.
        MemorySegment buf = a.allocate(2 * 1024, 2);
        int n = (int) GetFinalPathNameByHandleW.invoke(st, h, buf, 1024, 0);
        if (n <= 0 || n >= 1024) {
            int err = lastError(st);
            closeQuietly(h);
            throw fail("GetFinalPathNameByHandleW(" + folder + ")", err);
        }
        String real = readWstr(buf);
        if (real.startsWith("\\\\?\\")) real = real.substring(4);
        if (!stripSlash(real).equalsIgnoreCase(stripSlash(folder.toAbsolutePath().normalize().toString()))) {
            closeQuietly(h);
            throw new dev.valeria.vcc.workbench.WorkbenchException(folder + " actually opened as " + real + " (a folder on the way may be a junction), so its permissions weren't touched.");
        }
        return h;
    }

    private static String stripSlash(String p) {
        return p.endsWith("\\") && p.length() > 3 ? p.substring(0, p.length() - 1) : p;
    }

    static void write(Path folder, String sddl) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment h = open(a, st, folder, READ_CONTROL | WRITE_DAC);
            try {
                writeH(a, st, h, folder, sddl);
            } finally {
                closeQuietly(h);
            }
        }
    }

    private static void writeH(Arena a, MemorySegment st, MemorySegment h, Path folder, String sddl) throws Throwable {
        {
            MemorySegment psd = a.allocate(ADDRESS);
            if ((int) ConvertStringSecurityDescriptorToSecurityDescriptorW.invoke(st, wstr(a, sddl), 1, psd, MemorySegment.NULL) == 0) {
                throw fail("ConvertStringSecurityDescriptorToSecurityDescriptorW", lastError(st));
            }
            MemorySegment sd = psd.get(ADDRESS, 0);
            try {
                // Keep the DACL's flags exactly: "P" (protected) and "AI" (auto-inherited). SetKernelObjectSecurity
                // drops them unless the control bits ask for them and the matching (UN)PROTECTED flag is passed.
                String flags = daclFlags(sddl);
                boolean prot = flags.contains("P"), ai = flags.contains("AI");
                short bits = (short) ((ai ? SE_DACL_AUTO_INHERITED | SE_DACL_AUTO_INHERIT_REQ : 0) | (prot ? SE_DACL_PROTECTED : 0));
                short mask = (short) (SE_DACL_AUTO_INHERITED | SE_DACL_AUTO_INHERIT_REQ | SE_DACL_PROTECTED);
                if ((int) SetSecurityDescriptorControl.invoke(st, sd, mask, bits) == 0) throw fail("SetSecurityDescriptorControl", lastError(st));
                int info = DACL_SECURITY_INFORMATION | (prot ? PROTECTED_DACL_SECURITY_INFORMATION : UNPROTECTED_DACL_SECURITY_INFORMATION);
                if ((int) SetKernelObjectSecurity.invoke(st, h, info, sd) == 0) {
                    throw fail("SetKernelObjectSecurity(" + folder + ")", lastError(st));
                }
            } finally {
                MemorySegment ignored = (MemorySegment) LocalFree.invoke(st, sd);
            }
        }
    }

    /** The flags after "D:" (P, AI, AR), or "". */
    static String daclFlags(String sddl) {
        int d = sddl.indexOf("D:");
        if (d < 0) return "";
        int i = d + 2;
        while (i < sddl.length() && Character.isUpperCase(sddl.charAt(i))) i++;
        return sddl.substring(d + 2, i);
    }

    /**
     * The DACL's entries, each "(...)" with nested brackets kept whole (conditional entries such as
     * (XA;;FA;;;WD;(Member_of {SID(BA)})) contain brackets). Unbalanced text is refused rather than guessed at.
     * span receives where the entries start and end.
     */
    private static List<String> aces(String sddl, int[] span) throws WorkbenchException {
        int d = sddl.indexOf("D:");
        if (d < 0) throw new WorkbenchException("Unexpected permissions text (no DACL): " + sddl);
        int i = d + 2 + daclFlags(sddl).length();
        span[0] = i;
        List<String> out = new ArrayList<>();
        while (i < sddl.length() && sddl.charAt(i) == '(') {
            int depth = 0, j = i;
            for (; j < sddl.length(); j++) {
                char c = sddl.charAt(j);
                if (c == '(') depth++;
                else if (c == ')' && --depth == 0) break;
            }
            if (depth != 0) throw new WorkbenchException("Unexpected permissions text (unbalanced brackets): " + sddl);
            out.add(sddl.substring(i, j + 1));
            i = j + 1;
        }
        span[1] = i;
        return out;
    }

    /** The SDDL with our entry added after any explicit deny entries (Windows' canonical order), or unchanged if present. */
    static String withAce(String sddl, String capSid) throws WorkbenchException {
        String ace = ace(capSid);
        int[] span = new int[2];
        List<String> aces = aces(sddl, span);
        for (String x : aces) if (x.equalsIgnoreCase(ace)) return sddl;
        int at = 0;
        while (at < aces.size() && aces.get(at).startsWith("(D;") && !aces.get(at).split(";")[1].contains("ID")) at++;
        aces.add(at, ace);
        return sddl.substring(0, span[0]) + String.join("", aces) + sddl.substring(span[1]);
    }

    static String withoutAce(String sddl, String capSid) {
        String ace = ace(capSid);
        int i = sddl.toUpperCase(Locale.ROOT).indexOf(ace.toUpperCase(Locale.ROOT));
        return i < 0 ? sddl : sddl.substring(0, i) + sddl.substring(i + ace.length());
    }

    static boolean has(String sddl, String capSid) {
        return sddl.toUpperCase(Locale.ROOT).contains(ace(capSid).toUpperCase(Locale.ROOT));
    }

    /**
     * Adds the entry if missing. Saves the original first (backupDir), then reads the result back: it must be the
     * original plus exactly our entry, or the original is put back and this fails.
     * Returns false (changing nothing) when Windows says Sean isn't allowed to change this folder.
     */
    static boolean grant(Path folder, String capSid, Path backupDir) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment h;
            try {
                h = open(a, st, folder, READ_CONTROL | WRITE_DAC);
            } catch (WinError e) {
                if (e.code == ERROR_ACCESS_DENIED) return false; // Sean may not change this folder: an admin step
                throw e;
            }
            // One handle for read, change, check and undo: the folder can't be swapped between the steps.
            try {
                String before = readH(a, st, h, folder);
                if (has(before, capSid)) return true;
                String after = withAce(before, capSid);
                Path backup = backup(folder, before, capSid, backupDir);
                writeH(a, st, h, folder, after);
                String check = readH(a, st, h, folder);
                if (!withoutAce(check, capSid).equalsIgnoreCase(before) || !has(check, capSid)) {
                    writeH(a, st, h, folder, before);
                    String restored = readH(a, st, h, folder);
                    throw new WorkbenchException("The permissions on " + folder + " didn't come out as expected, so they were put back"
                            + (restored.equalsIgnoreCase(before) ? "" : " (WARNING: the restore also differs: " + restored + "; the original is saved in " + backup + ")")
                            + ". Expected " + after + " but read " + check + ".");
                }
                return true;
            } finally {
                closeQuietly(h);
            }
        }
    }

    /**
     * A new file for every change (never reused, never through a link), with the permissions from just before it.
     * Two changes in the same millisecond (a grant and a revoke in a test) take the next free number, so the newer
     * file still sorts after the older one.
     */
    private static Path backup(Path folder, String before, String capSid, Path backupDir) throws java.io.IOException {
        Files.createDirectories(backupDir);
        long stamp = System.currentTimeMillis();
        for (int i = 0; ; i++) {
            Path backup = backupDir.resolve(backupName(folder) + "." + (stamp + i) + "." + Integer.toHexString(capSid.hashCode()) + ".sddl");
            try {
                Files.writeString(backup, folder + "\n" + before + "\n", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE_NEW,
                        java.nio.file.StandardOpenOption.WRITE, java.nio.file.LinkOption.NOFOLLOW_LINKS);
                return backup;
            } catch (java.nio.file.FileAlreadyExistsException e) {
                if (i >= 1000) throw e;
            }
        }
    }

    static void revoke(Path folder, String capSid) throws Throwable {
        revoke(folder, capSid, null);
    }

    /** Removes exactly our entry again, through one handle. Saves the permissions from just before if backupDir is given. */
    static void revoke(Path folder, String capSid, Path backupDir) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment h = open(a, st, folder, READ_CONTROL | WRITE_DAC);
            try {
                String now = readH(a, st, h, folder);
                if (!has(now, capSid)) return;
                String want = withoutAce(now, capSid);
                if (backupDir != null) backup(folder, now, capSid, backupDir);
                writeH(a, st, h, folder, want);
                String got = readH(a, st, h, folder);
                if (!got.equalsIgnoreCase(want)) throw new WorkbenchException("After removing the entry, " + folder + " reads " + got + " instead of " + want + ".");
            } finally {
                closeQuietly(h);
            }
        }
    }

    /** A saved permissions file and the text in it. */
    record Saved(Path file, String sddl) {}

    /** The newest saved permissions of this folder from before our entry was added, or null. */
    static Saved original(Path folder, String capSid, Path backupDir) throws java.io.IOException {
        if (!Files.isDirectory(backupDir)) return null;
        Pattern name = Pattern.compile(Pattern.quote(backupName(folder)) + "\\.(\\d+)\\.[0-9a-f]+\\.sddl");
        Saved best = null;
        long newest = -1;
        List<Path> files;
        try (var s = Files.list(backupDir)) {
            files = s.toList();
        }
        for (Path f : files) {
            Matcher m = name.matcher(f.getFileName().toString());
            if (!m.matches() || Long.parseLong(m.group(1)) <= newest) continue;
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            if (lines.size() < 2 || !lines.get(0).equalsIgnoreCase(folder.toString()) || has(lines.get(1), capSid)) continue;
            newest = Long.parseLong(m.group(1));
            best = new Saved(f, lines.get(1));
        }
        return best;
    }

    static String backupName(Path folder) {
        return folder.toString().replaceAll("[^A-Za-z0-9]+", "_");
    }
}
