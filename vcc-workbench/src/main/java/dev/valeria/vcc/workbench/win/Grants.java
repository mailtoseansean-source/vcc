package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Gives one AppContainer access to one folder by adding an inheritable ACE for its SID with icacls.
 * Everything not granted stays unreachable for the sandbox (Windows enforces this, not the helper).
 * Grants are remembered in ~/.vcc/workbench/grants.txt so big folders are not re-walked every launch.
 */
final class Grants {
    private final Path file;
    private final String systemRoot;
    private final Set<String> done = ConcurrentHashMap.newKeySet();

    Grants(Path file, String systemRoot) throws IOException {
        this.file = file;
        this.systemRoot = systemRoot;
        if (Files.exists(file)) done.addAll(Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    static List<String> grantCommand(String systemRoot, String sid, Path folder, boolean write) {
        return List.of(systemRoot + "\\System32\\icacls.exe", folder.toString(), "/grant",
                "*" + sid + ":(OI)(CI)" + (write ? "M" : "RX"), "/Q");
    }

    synchronized void ensure(String sid, Path folder, boolean write) throws WorkbenchException, IOException {
        Path f = folder.toAbsolutePath().normalize();
        String key = sid + "|" + (write ? "M" : "RX") + "|" + f.toString().toLowerCase(Locale.ROOT);
        if (done.contains(key)) return;
        if (write) Files.createDirectories(f);
        if (!Files.isDirectory(f)) throw new WorkbenchException("Can't grant the sandbox " + f + ": it isn't a folder.");
        Result r = run(grantCommand(systemRoot, sid, f, write));
        if (r.code == 0) {
            done.add(key);
            Files.createDirectories(file.getParent());
            Files.writeString(file, String.join("\n", done) + "\n", StandardCharsets.UTF_8);
            return;
        }
        // Read-only folders we don't own (a JDK in Program Files) are often readable by every AppContainer already.
        if (!write && everyAppContainerCanRead(f)) return;
        throw new WorkbenchException("Couldn't give the sandbox " + (write ? "write" : "read") + " access to " + f
                + " (icacls exit " + r.code + ": " + r.out.strip() + "), so nothing was started.");
    }

    /**
     * Java and Gradle look up every parent folder's exact name (toRealPath lists each parent), so each parent of a
     * granted folder must be listable by the sandbox. This grants the shared "vccworkbenchparentlist" capability
     * the right to list names (RD) and read attributes (RA) of that one folder only: not inherited, no file contents.
     * Folders Sean doesn't own (C:\ and C:\Users) need this once from an admin terminal; until then nothing starts.
     */
    synchronized void ensureParents(String capSid, Path folder) throws WorkbenchException, IOException {
        List<Path> missing = new ArrayList<>();
        for (Path p = folder.toAbsolutePath().normalize().getParent(); p != null; p = p.getParent()) {
            String key = capSid + "|L|" + p.toString().toLowerCase(Locale.ROOT);
            if (done.contains(key)) continue;
            // Already ours, already open to every AppContainer (Program Files), or ours to grant (folders Sean owns).
            if (hasAce(p, capSid) || everyAppContainerCanRead(p) || run(listCommand(systemRoot, capSid, p)).code == 0) {
                done.add(key);
                continue;
            }
            missing.add(p);
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, String.join("\n", done) + "\n", StandardCharsets.UTF_8);
        if (!missing.isEmpty()) {
            StringBuilder b = new StringBuilder("The sandbox needs to list folder names (not read files) in ").append(missing)
                    .append(", and only an administrator can allow that for these Windows folders. Once, in an admin terminal:");
            for (Path p : missing) b.append("\n  ").append(String.join(" ", adminCommand(capSid, p)));
            b.append("\nNothing was started.");
            throw new WorkbenchException(b.toString());
        }
    }

    static List<String> listCommand(String systemRoot, String capSid, Path folder) {
        return List.of(systemRoot + "\\System32\\icacls.exe", folder.toString(), "/grant", "*" + capSid + ":(RD,RA,X,S)", "/Q");
    }

    static List<String> adminCommand(String capSid, Path folder) {
        String f = folder.toString();
        return List.of("icacls", f.endsWith("\\") ? "\"" + f + "\\\"" : "\"" + f + "\"", "/grant", "*" + capSid + ":(RD,RA,X,S)");
    }

    private boolean hasAce(Path f, String sid) throws IOException {
        Result r = run(List.of(systemRoot + "\\System32\\icacls.exe", f.toString()));
        return r.code == 0 && r.out.toUpperCase(Locale.ROOT).contains(sid.toUpperCase(Locale.ROOT) + ":");
    }

    private boolean everyAppContainerCanRead(Path f) throws IOException {
        Result r = run(List.of(systemRoot + "\\System32\\icacls.exe", f.toString()));
        if (r.code != 0) return false;
        for (String line : r.out.split("\\R")) {
            String l = line.toUpperCase(Locale.ROOT);
            if ((l.contains("ALL APPLICATION PACKAGES") || l.contains("S-1-15-2-1:")) && (l.contains("(RX)") || l.contains("(F)") || l.contains("(M)") || l.contains("(R)"))) {
                return true;
            }
        }
        return false;
    }

    private record Result(int code, String out) {}

    private static Result run(List<String> cmd) throws IOException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readAllBytes();
        try {
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new Result(-1, "icacls timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            return new Result(-1, "interrupted");
        }
        return new Result(p.exitValue(), new String(out, StandardCharsets.UTF_8));
    }

    static List<String> describe(Set<String> keys) {
        return new ArrayList<>(keys);
    }
}
