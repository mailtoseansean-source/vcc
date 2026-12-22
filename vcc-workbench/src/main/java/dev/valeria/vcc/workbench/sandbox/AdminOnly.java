package dev.valeria.vcc.workbench.sandbox;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a file's owner and permission text (SDDL) and says whether anyone but Windows and administrators can change
 * the file. Anything it can't read counts as a problem.
 */
public final class AdminOnly {
    /** SYSTEM, Administrators, the built-in Administrator account, and Windows' own installer service. */
    private static final Set<String> TRUSTED = Set.of("SY", "BA", "LA", "S-1-5-18", "S-1-5-32-544",
            "S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464");
    /** Two-letter rights that only read: list/read data, read attributes, traverse, read permissions, generic read and execute. */
    private static final Set<String> READ_ONLY = Set.of("CC", "SW", "WP", "LO", "RC", "FR", "FX", "GR", "GX");
    /** Write, append, write attributes, delete, delete child, change permissions or owner, generic write/all. */
    private static final long CHANGES = 0x2 | 0x4 | 0x10 | 0x40 | 0x100 | 0x10000 | 0x40000 | 0x80000 | 0x02000000L | 0x10000000L | 0x40000000L;
    private static final Pattern TEXT = Pattern.compile("O:(S-1-[0-9-]+|[A-Z]{2})(?:G:(?:S-1-[0-9-]+|[A-Z]{2}))?D:[A-Z]*(\\(.*\\))");

    private AdminOnly() {}

    /** Why someone else could change it, or null when only administrators and Windows can. */
    public static String problem(String sddl) {
        Matcher m = TEXT.matcher(sddl);
        if (!m.matches()) return "its permissions couldn't be read (" + sddl + ")";
        if (!TRUSTED.contains(m.group(1))) return "it is owned by " + m.group(1) + ", not by administrators";
        String s = m.group(2);
        for (int i = 0; i < s.length(); ) {
            int depth = 0, j = i;
            for (; j < s.length(); j++) {
                if (s.charAt(j) == '(') depth++;
                else if (s.charAt(j) == ')') depth--;
                if (depth == 0) break;
            }
            if (s.charAt(i) != '(' || j == s.length()) return "its permissions couldn't be read (" + sddl + ")";
            String entry = s.substring(i + 1, j);
            i = j + 1;
            String[] f = entry.split(";", 7);
            if (f.length < 6) return "its permissions couldn't be read (" + sddl + ")";
            if (f[0].equals("D") || f[0].equals("OD") || f[0].equals("XD")) continue;
            boolean onlyForNewFiles = f[1].contains("IO");
            if (TRUSTED.contains(f[5]) || f[5].equals("CO") && onlyForNewFiles) continue; // new files' creator: an administrator
            if (canChange(f[2])) return f[5] + " can change it (" + f[2] + ")";
        }
        return null;
    }

    private static boolean canChange(String rights) {
        if (rights.startsWith("0x")) {
            try {
                return (Long.parseLong(rights.substring(2), 16) & CHANGES) != 0;
            } catch (NumberFormatException e) {
                return true;
            }
        }
        if (rights.length() % 2 != 0) return true;
        for (int i = 0; i < rights.length(); i += 2) if (!READ_ONLY.contains(rights.substring(i, i + 2))) return true;
        return false;
    }
}
