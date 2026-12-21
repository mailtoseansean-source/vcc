package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;
import dev.valeria.vcc.workbench.sandbox.LaunchLock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gives one AppContainer access to one folder with icacls. Everything not granted stays unreachable for the
 * sandbox (Windows enforces this, not the helper). Before every launch the folder's ACL is read again, so a grant
 * that was removed (folder recreated, permissions reset) is put back instead of trusted from a cache.
 *
 * <p>Writable folders get two ACEs: modify for everything inside (inherit-only), and read + write but not DELETE
 * on the folder itself, so a sandbox can't delete or replace the folder it was given.
 */
final class Grants {
    private final String systemRoot;
    private final Path backupDir;

    Path backupDir() {
        return backupDir;
    }

    Grants(Path grantsFile, String systemRoot) {
        this.systemRoot = systemRoot;
        this.backupDir = grantsFile.getParent().resolve("acl-backup");
    }

    record Ace(Set<String> flags, Set<String> rights) {}

    static final Ace INSIDE_WRITE = new Ace(Set.of("OI", "CI", "IO"), Set.of("M"));
    static final Ace ROOT_WRITE = new Ace(Set.of(), Set.of("RX", "W"));
    static final Ace READ_ONLY = new Ace(Set.of("OI", "CI"), Set.of("RX"));
    static final Ace PARENT_LIST = new Ace(Set.of(), Set.of("RD", "RA", "X", "S"));

    static String spec(Ace ace) {
        StringBuilder b = new StringBuilder();
        for (String f : List.of("OI", "CI", "IO")) if (ace.flags.contains(f)) b.append('(').append(f).append(')');
        return b.append('(').append(String.join(",", new TreeSet<>(ace.rights))).append(')').toString();
    }

    static List<String> grantCommand(String systemRoot, String sid, Path folder, Ace ace) {
        return List.of(systemRoot + "\\System32\\icacls.exe", folder.toString(), "/grant", "*" + sid + ":" + spec(ace), "/Q");
    }

    synchronized void ensure(String sid, Path folder, boolean write) throws WorkbenchException, IOException {
        Path f = folder.toAbsolutePath().normalize();
        if (write) Files.createDirectories(f);
        if (!Files.isDirectory(f)) throw new WorkbenchException("Can't grant the sandbox " + f + ": it isn't a folder.");
        List<Ace> wanted = write ? List.of(INSIDE_WRITE, ROOT_WRITE) : List.of(READ_ONLY);
        String acl = acl(f);
        for (Ace ace : wanted) {
            if (acl != null && hasAllow(acl, f, sid, ace)) continue;
            Result r = run(grantCommand(systemRoot, sid, f, ace));
            if (r.code == 0) continue;
            // Read-only folders we don't own (a JDK in Program Files) are often readable by every AppContainer already.
            if (!write && acl != null && everyAppContainer(acl, f, Set.of("RX", "R", "M", "F"))) continue;
            throw new WorkbenchException("Couldn't give the sandbox " + (write ? "write" : "read") + " access to " + f
                    + " (icacls exit " + r.code + ": " + r.out.strip() + "), so nothing was started.");
        }
    }

    /**
     * Java and Gradle look up every parent folder's exact name (toRealPath lists each parent), so each parent of a
     * granted folder must be listable. The shared "vccworkbenchparentlist" capability gets list (RD), read
     * attributes (RA), traverse (X) and synchronize (S) on that one folder only, not inherited. This shows the
     * names, sizes and dates of entries in those parent folders, never file contents. Folders Sean doesn't own
     * (C:\ and C:\Users) need it once from an admin terminal; until then nothing starts.
     */
    synchronized void ensureParents(String capSid, Path folder) throws WorkbenchException, IOException {
        List<Path> missing = new ArrayList<>();
        for (Path p = folder.toAbsolutePath().normalize().getParent(); p != null; p = p.getParent()) {
            try {
                String sddl = ParentAcl.read(p);
                if (ParentAcl.has(sddl, capSid)) continue;
                String acl = acl(p);
                if (acl != null && everyAppContainer(acl, p, Set.of("RX", "R", "M", "F"))) continue;
                if (ParentAcl.grant(p, capSid, backupDir)) continue;
            } catch (WorkbenchException | IOException e) {
                throw e;
            } catch (Throwable t) {
                throw new WorkbenchException("Couldn't check or change the permissions on " + p + ": " + t.getMessage() + ". Nothing was started.");
            }
            missing.add(p);
        }
        if (!missing.isEmpty()) {
            throw new WorkbenchException("The sandbox needs to list folder names (not read files) in " + missing
                    + ", and only an administrator can allow that for these Windows folders. Run workbench_status for the exact"
                    + " one-time command, what it changes and how to undo it. Nothing was started.");
        }
    }

    static List<String> adminCommand(String capSid, Path folder) {
        String f = folder.toString();
        return List.of("icacls", f.endsWith("\\") ? "\"" + f + "\\\"" : "\"" + f + "\"", "/grant", "*" + capSid + ":" + spec(PARENT_LIST));
    }

    private String acl(Path f) throws IOException {
        Result r = run(List.of(systemRoot + "\\System32\\icacls.exe", f.toString()));
        return r.code == 0 ? r.out : null;
    }

    private static final Pattern GROUP = Pattern.compile("\\(([^)]*)\\)");

    /** The ACE groups of the lines for {@code who} (a SID or name), parsed; DENY entries are skipped. */
    static List<Ace> aces(String icaclsOutput, Path f, String who) {
        List<Ace> out = new ArrayList<>();
        String path = f.toString().toUpperCase(Locale.ROOT);
        for (String raw : icaclsOutput.split("\\R")) {
            String line = raw.strip();
            String upper = line.toUpperCase(Locale.ROOT);
            if (upper.startsWith(path + " ")) line = line.substring(path.length()).strip(); // first line starts with the path
            int at = line.toUpperCase(Locale.ROOT).indexOf(who.toUpperCase(Locale.ROOT) + ":");
            if (at != 0) continue;
            String rest = line.substring(who.length() + 1);
            List<String> groups = new ArrayList<>();
            Matcher m = GROUP.matcher(rest);
            while (m.find()) groups.add(m.group(1).toUpperCase(Locale.ROOT));
            if (groups.isEmpty() || groups.contains("DENY")) continue;
            Set<String> rights = new TreeSet<>(List.of(groups.get(groups.size() - 1).split(",")));
            Set<String> flags = new TreeSet<>(groups.subList(0, groups.size() - 1));
            flags.remove("I"); // inherited from the parent: still applies
            out.add(new Ace(flags, rights));
        }
        return out;
    }

    static boolean hasAllow(String icaclsOutput, Path f, String sid, Ace wanted) {
        return aces(icaclsOutput, f, sid).stream().anyMatch(a -> a.flags.equals(wanted.flags) && a.rights.containsAll(wanted.rights));
    }

    /** True when every AppContainer may already read this folder itself (not inherit-only, not deny). */
    static boolean everyAppContainer(String icaclsOutput, Path f, Set<String> anyOf) {
        for (String who : List.of("APPLICATION PACKAGE AUTHORITY\\ALL APPLICATION PACKAGES", "S-1-15-2-1")) {
            for (Ace a : aces(icaclsOutput, f, who)) {
                if (!a.flags.contains("IO") && a.rights.stream().anyMatch(anyOf::contains)) return true;
            }
        }
        return false;
    }

    private record Result(int code, String out) {}

    /** Runs icacls with a real time limit: output is drained on another thread so waitFor's timeout works. */
    private static Result run(List<String> cmd) throws IOException {
        Process p;
        synchronized (LaunchLock.LOCK) {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        }
        p.getOutputStream().close();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread drain = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                in.transferTo(buf);
            } catch (IOException ignored) {
                // process ended
            }
        }, "vcc-icacls-drain");
        drain.setDaemon(true);
        drain.start();
        try {
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new Result(-1, "icacls timed out after 120 s");
            }
            drain.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            return new Result(-1, "interrupted");
        }
        return new Result(p.exitValue(), buf.toString(StandardCharsets.UTF_8));
    }
}
