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

    private final Path manifest;
    private final Path workspace;

    Grants(Path grantsFile, String systemRoot) {
        this(grantsFile, systemRoot, null);
    }

    Grants(Path grantsFile, String systemRoot, Path workspace) {
        this.systemRoot = systemRoot;
        this.backupDir = grantsFile.getParent().resolve("acl-backup");
        this.manifest = grantsFile.getParent().resolve("granted.tsv");
        this.workspace = workspace == null ? null : workspace.toAbsolutePath().normalize();
    }

    Path manifest() {
        return manifest;
    }

    /**
     * Every permission entry the helper adds is written here first ("kind TAB sid TAB folder"), so revokeAll can
     * remove each one later even after a crash. Written before the change, so nothing is ever added unrecorded.
     */
    private void record(String kind, String sid, Path folder) throws IOException {
        String line = kind + "\t" + sid + "\t" + folder + "\n";
        Files.createDirectories(manifest.getParent());
        if (Files.isSymbolicLink(manifest)) throw new IOException(manifest + " is a link; not writing there.");
        if (Files.exists(manifest) && Files.readString(manifest, StandardCharsets.UTF_8).contains(line)) return;
        Files.writeString(manifest, line, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND, java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    /** Removes every entry listed in the manifest. Returns one line per entry; entries that fail stay listed. */
    synchronized String revokeAll() throws IOException {
        if (!Files.exists(manifest)) return "Nothing to remove: no grants recorded.";
        StringBuilder report = new StringBuilder();
        List<String> keep = new ArrayList<>();
        for (String line : Files.readAllLines(manifest, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", 3);
            if (f.length != 3) continue;
            Path folder = Path.of(f[2]);
            // Anyone running as Sean can edit this list: only ever remove sandbox entries (S-1-15-...), never others.
            if (!f[1].startsWith("S-1-15-") || !f[1].matches("S-1-15-[0-9-]+")) {
                report.append("skipped ").append(folder).append(": not a sandbox entry (").append(f[1]).append(")\n");
                continue;
            }
            try {
                if (!dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(folder)) {
                    report.append("gone    ").append(folder).append('\n');
                    continue;
                }
                if (f[0].equals("parent")) {
                    ParentAcl.revoke(folder, f[1]);
                } else {
                    Result r = run(List.of(systemRoot + "\\System32\\icacls.exe", folder.toString(), "/remove:g", "*" + f[1], "/Q"));
                    if (r.code != 0) throw new IOException("icacls exit " + r.code + ": " + r.out.strip());
                }
                report.append("removed ").append(f[0]).append(' ').append(folder).append('\n');
            } catch (Throwable t) {
                keep.add(line);
                report.append("FAILED  ").append(folder).append(": ").append(t.getMessage()).append('\n');
            }
        }
        Files.write(manifest, keep, StandardCharsets.UTF_8);
        return report.toString();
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
        // icacls changes what a junction points to, so the folder and (inside VCC) every folder above it must be real.
        if (!dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(f)) throw new WorkbenchException("Can't grant the sandbox " + f + ": it is a link or junction.");
        if (workspace != null && f.startsWith(workspace)) dev.valeria.vcc.workbench.sandbox.Links.requireNone(workspace, f);
        List<Ace> wanted = write ? List.of(INSIDE_WRITE, ROOT_WRITE) : List.of(READ_ONLY);
        String acl = acl(f);
        for (Ace ace : wanted) {
            if (acl != null && hasAllow(acl, f, sid, ace)) continue;
            record(write ? "write" : "read", sid, f);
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
     * names, sizes and dates of entries in those parent folders, never file contents. Folders outside VCC (C:\,
     * C:\Users and the home folder) need it once from a command Sean runs himself; until then nothing starts.
     */
    /**
     * Inside the VCC workspace a parent folder gets an entry for this one sandbox ({@code boxSid}), so one sandbox
     * can't list the names in another's folders. Outside it (C:\\, C:\\Users, your user folder) the shared
     * capability is used, so the one-time admin step covers every sandbox.
     */
    synchronized void ensureParents(String capSid, String boxSid, Path folder) throws WorkbenchException, IOException {
        List<Path> missing = new ArrayList<>();
        for (Path p = folder.toAbsolutePath().normalize().getParent(); p != null; p = p.getParent()) {
            String who = workspace != null && p.startsWith(workspace) ? boxSid : capSid;
            try {
                String sddl = ParentAcl.read(p);
                if (ParentAcl.has(sddl, who)) continue;
                String acl = acl(p);
                if (acl != null && everyAppContainer(acl, p, Set.of("RX", "R", "M", "F"))) continue;
                // Folders outside VCC (C:\\, C:\\Users, the home folder) change only when Sean runs --parent-list grant.
                if (who.equals(boxSid) && workspace != null && p.startsWith(workspace)) {
                    record("parent", who, p);
                    if (ParentAcl.grant(p, who, backupDir)) continue;
                }
            } catch (WorkbenchException | IOException e) {
                throw e;
            } catch (Throwable t) {
                throw new WorkbenchException("Couldn't check or change the permissions on " + p + ": " + t.getMessage() + ". Nothing was started.");
            }
            missing.add(p);
        }
        if (!missing.isEmpty()) {
            throw new WorkbenchException("The sandbox needs to list folder names (not read files) in " + missing
                    + ", and the helper never changes folders outside VCC by itself. Run workbench_status for the exact"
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
