package dev.valeria.vcc.core.safety;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Decides which commands run without asking Sean first. Anything not listed here asks. */
public final class CommandPolicy {
    private static final Set<String> READ_ONLY_ROOTS = Set.of("help", "list", "seed", "locate");
    private static final List<String> READ_ONLY_PREFIXES = List.of("data get ", "time query ", "scoreboard objectives list");

    private CommandPolicy() {}

    /** Trims and drops one leading slash. */
    public static String normalise(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.startsWith("/")) s = s.substring(1);
        return s.trim();
    }

    /** The command's first word in lower case, with a "minecraft:" prefix removed. Other namespaces stay. */
    public static String root(String normalised) {
        String first = normalised.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        return first.startsWith("minecraft:") ? first.substring("minecraft:".length()) : first;
    }

    private static String withoutNamespace(String normalised) {
        String[] parts = normalised.split("\\s+", 2);
        return root(normalised) + (parts.length > 1 ? " " + parts[1] : "");
    }

    /** Index of the first character the server would kick for (section sign, control characters, DEL), or -1. */
    public static int disallowedCharAt(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00a7' || c < ' ' || c == 127) return i;
        }
        return -1;
    }

    /** @param creativeOrSpectator self-teleports skip the prompt only when Sean can't fall or die */
    public static boolean needsConfirmation(String normalised, boolean creativeOrSpectator) {
        if (!creativeOrSpectator) {
            String root = root(normalised);
            if (root.equals("tp") || root.equals("teleport")) return true;
        }
        return needsConfirmation(normalised);
    }

    public static boolean needsConfirmation(String normalised) {
        String root = root(normalised);
        String cmd = withoutNamespace(normalised);
        String[] words = cmd.split("\\s+");
        if (READ_ONLY_ROOTS.contains(root)) return false;
        for (String p : READ_ONLY_PREFIXES) if (cmd.startsWith(p) || cmd.equals(p.trim())) return false;
        if (root.equals("gamerule") && words.length == 2) return false;
        if ((root.equals("tp") || root.equals("teleport")) && words.length >= 3 && words[1].equals("@s")) return false;
        return true;
    }

    /** True for this mod's own /vcc command and any other client-side command root. */
    public static boolean isClientSide(String normalised, Set<String> clientRoots) {
        String first = normalised.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        int colon = first.indexOf(':');
        String name = colon >= 0 ? first.substring(colon + 1) : first;
        String namespace = colon >= 0 ? first.substring(0, colon) : "";
        return name.equals("vcc") || namespace.equals("vcc") || clientRoots.contains(first) || clientRoots.contains(name);
    }
}
