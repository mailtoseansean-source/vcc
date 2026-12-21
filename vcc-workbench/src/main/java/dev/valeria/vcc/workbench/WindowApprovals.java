package dev.valeria.vcc.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Shows the Allow/Deny window as its own program. The Claude app starts the helper with its windows hidden, and Windows
 * applies that to the first window the helper itself opens, so a window inside the helper never appeared.
 * Only exit code {@link ApprovalWindow#ALLOW_EXIT_CODE} means Allow; anything else, a crash or no answer in time means Deny.
 */
public final class WindowApprovals implements Approvals {
    private final Path asksDir;
    private final Duration timeout;
    private final Function<Path, List<String>> launcher;

    /** {@code launcher}: the command that shows the window for one question file. */
    public WindowApprovals(Path asksDir, Duration timeout, Function<Path, List<String>> launcher) {
        this.asksDir = asksDir;
        this.timeout = timeout;
        this.launcher = launcher;
    }

    /** The real launcher: javaw (no console) from the helper's own Java, running ApprovalWindow from the helper's jar. */
    public static Function<Path, List<String>> defaultLauncher() {
        Path bin = Path.of(System.getProperty("java.home"), "bin");
        Path javaw = bin.resolve(Workspace.isWindows() ? "javaw.exe" : "java");
        String jar;
        try {
            jar = Path.of(WindowApprovals.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (Exception e) {
            jar = System.getProperty("java.class.path");
        }
        String cp = jar;
        return q -> List.of(javaw.toString(), "--enable-native-access=ALL-UNNAMED", "-cp", cp, ApprovalWindow.class.getName(), q.toString());
    }

    @Override public synchronized boolean ask(String title, String body) {
        Path question = null;
        Process p = null;
        try {
            Files.createDirectories(asksDir);
            question = asksDir.resolve("ask-" + UUID.randomUUID() + ".txt");
            Files.writeString(question, title + "\n" + body, StandardCharsets.UTF_8);
            synchronized (dev.valeria.vcc.workbench.sandbox.LaunchLock.LOCK) {
                p = new ProcessBuilder(launcher.apply(question)).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            }
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) return false;
            return p.exitValue() == ApprovalWindow.ALLOW_EXIT_CODE;
        } catch (IOException | RuntimeException e) {
            System.err.println("[vcc-workbench] the Allow window couldn't open: " + e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (p != null && p.isAlive()) JobRunner.killTree(p.toHandle());
            if (question != null) {
                try {
                    Files.deleteIfExists(question);
                } catch (IOException ignored) {
                    // left for the next start's cleanup
                }
            }
        }
    }
}
