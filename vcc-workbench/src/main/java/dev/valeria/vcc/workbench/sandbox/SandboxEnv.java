package dev.valeria.vcc.workbench.sandbox;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A clean environment for sandboxed jobs: a few system values, the job's own values, and home, app-data and
 * temp folders that point inside the sandbox. Nothing else from the helper's environment (tokens, user name,
 * the user's PATH) is passed on. This is enforced: the child only ever sees this block.
 */
public final class SandboxEnv {
    static final Set<String> SYSTEM = Set.of("SystemRoot", "windir", "SystemDrive", "ComSpec", "PATHEXT", "NUMBER_OF_PROCESSORS",
            "PROCESSOR_ARCHITECTURE", "PROCESSOR_IDENTIFIER", "PROCESSOR_LEVEL", "PROCESSOR_REVISION", "OS", "ProgramFiles",
            "ProgramFiles(x86)", "ProgramW6432", "CommonProgramFiles", "ProgramData");

    private SandboxEnv() {}

    public static Map<String, String> build(Map<String, String> parent, Path home, Path tmp, Map<String, String> job) {
        Map<String, String> env = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        parent.forEach((k, v) -> { if (SYSTEM.stream().anyMatch(s -> s.equalsIgnoreCase(k))) env.put(k, v); });
        String root = env.getOrDefault("SystemRoot", "C:\\Windows");
        env.putAll(job);
        env.put("PATH", root + "\\System32;" + root + ";" + root + "\\System32\\Wbem");
        String h = home.toString();
        env.put("USERPROFILE", h);
        env.put("HOME", h);
        env.put("APPDATA", h + java.io.File.separator + "AppData" + java.io.File.separator + "Roaming");
        env.put("LOCALAPPDATA", h + java.io.File.separator + "AppData" + java.io.File.separator + "Local");
        env.put("TEMP", tmp.toString());
        env.put("TMP", tmp.toString());
        return env;
    }

    /** CreateProcess environment block: NAME=value entries sorted case-insensitively, each NUL-terminated, then one more NUL. */
    public static String block(Map<String, String> env) {
        Map<String, String> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(env);
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            String k = e.getKey(), v = e.getValue();
            if (k.isEmpty() || k.indexOf('=') >= 0 || k.indexOf('\0') >= 0 || v.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Bad environment entry " + k);
            }
            b.append(k).append('=').append(v).append('\0');
        }
        return b.append('\0').toString();
    }
}
