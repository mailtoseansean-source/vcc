package dev.valeria.vcc.workbench.sandbox;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Rewrites real folder paths to drive-letter paths (C:\Users\mailt\VCC\plugins\a becomes V:\plugins\a) everywhere a
 * sandboxed process sees them: command, working folder, environment and grants. The drive letter's root is the
 * folder itself, so Java's toRealPath never needs to list C:\, C:\Users or the home folder.
 */
public final class PathMapper {
    private final Map<String, String> roots = new LinkedHashMap<>(); // real root (no trailing \) -> "V:"

    public PathMapper(Map<String, String> realRootToLetter) {
        realRootToLetter.entrySet().stream()
                .sorted((a, b) -> b.getKey().length() - a.getKey().length()) // longest first
                .forEach(e -> roots.put(strip(e.getKey()), e.getValue()));
    }

    private static String strip(String s) {
        return s.endsWith("\\") && s.length() > 3 ? s.substring(0, s.length() - 1) : s;
    }

    /** Replaces every mapped root in {@code s} that is followed by a separator or the end of a word. */
    public String map(String s) {
        if (s == null) return null;
        String out = s;
        for (Map.Entry<String, String> e : roots.entrySet()) {
            String root = e.getKey(), letter = e.getValue();
            StringBuilder b = new StringBuilder();
            String lower = out.toLowerCase(Locale.ROOT), rootLower = root.toLowerCase(Locale.ROOT);
            int i = 0;
            while (true) {
                int at = lower.indexOf(rootLower, i);
                if (at < 0) break;
                int end = at + root.length();
                boolean startOk = at == 0 || " \"';=,".indexOf(out.charAt(at - 1)) >= 0;
                boolean endOk = end == out.length() || "\\ \"';,".indexOf(out.charAt(end)) >= 0;
                if (startOk && endOk) {
                    b.append(out, i, at).append(letter);
                    if (end == out.length() || out.charAt(end) != '\\') b.append('\\');
                    i = end;
                } else {
                    b.append(out, i, at + 1);
                    i = at + 1;
                }
            }
            b.append(out.substring(i));
            out = b.toString();
        }
        return out;
    }

    public Path map(Path p) {
        return Path.of(map(p.toString()));
    }

    private List<Path> mapAll(List<Path> ps) {
        List<Path> out = new ArrayList<>();
        for (Path p : ps) out.add(map(p));
        return out;
    }

    public LaunchSpec map(LaunchSpec s) {
        List<String> cmd = new ArrayList<>();
        for (String c : s.command()) cmd.add(map(c));
        Map<String, String> env = new LinkedHashMap<>();
        s.env().forEach((k, v) -> env.put(k, map(v)));
        return new LaunchSpec(cmd, map(s.dir()), env, s.limits(), s.sandboxName(), mapAll(s.readWrite()), mapAll(s.readOnly()),
                s.network(), map(s.home()), map(s.tmp()));
    }
}
