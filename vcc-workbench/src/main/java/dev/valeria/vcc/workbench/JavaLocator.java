package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds a Java 21 home. Never falls back to another version. */
public final class JavaLocator {
    public static final List<Path> DEFAULT_SEARCH = List.of(
            Path.of("C:\\Program Files\\Eclipse Adoptium"),
            Path.of("C:\\Program Files\\Java"),
            Path.of("C:\\Program Files\\Microsoft"));
    private static final Pattern VERSION = Pattern.compile("JAVA_VERSION=\"([0-9][0-9.]*)");

    private JavaLocator() {}

    public static String javaExe() {
        return Workspace.isWindows() ? "java.exe" : "java";
    }

    /** The override if it is a Java 21 home, else the newest Java 21 home in the search folders. */
    public static Optional<Path> find21(Optional<Path> override, List<Path> searchDirs) {
        if (override.isPresent()) {
            return version(override.get()).filter(v -> v.startsWith("21")).map(v -> override.get());
        }
        List<Path> homes = new ArrayList<>();
        for (Path dir : searchDirs) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isDirectory).forEach(homes::add);
            } catch (IOException ignored) {
                // unreadable folder: skip it
            }
        }
        return homes.stream()
                .filter(h -> version(h).map(v -> v.equals("21") || v.startsWith("21.")).orElse(false))
                .max(Comparator.comparing(h -> versionKey(version(h).orElse("0"))));
    }

    /** JAVA_VERSION from the home's release file, if the home has a java executable. */
    public static Optional<String> version(Path home) {
        if (!Files.isRegularFile(home.resolve("bin").resolve(javaExe()))) return Optional.empty();
        try {
            Matcher m = VERSION.matcher(Files.readString(home.resolve("release")));
            return m.find() ? Optional.of(m.group(1)) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static String versionKey(String v) {
        StringBuilder b = new StringBuilder();
        for (String part : v.split("\\.")) b.append(String.format("%08d", Long.parseLong(part.isEmpty() ? "0" : part)));
        return b.toString();
    }
}
