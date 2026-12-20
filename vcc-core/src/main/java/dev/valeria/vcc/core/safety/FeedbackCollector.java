package dev.valeria.vcc.core.safety;

import java.util.ArrayList;
import java.util.List;

/** Collects system/game messages that arrive in a time window after a command is sent. Player chat is ignored. */
public final class FeedbackCollector {
    /** command: vanilla command feedback; other: system lines in the window that may be unrelated. */
    public record Result(List<String> command, List<String> other) {}

    private static final List<String> COMMAND_KEY_PREFIXES =
            List.of("commands.", "command.", "argument.", "arguments.", "parsing.", "permissions.");

    private boolean open;
    private long from;
    private long until;
    private final List<String> lines = new ArrayList<>();
    private final List<String> otherLines = new ArrayList<>();

    /** True for translation keys of vanilla command feedback and command errors. */
    public static boolean isCommandKey(String key) {
        if (key == null) return false;
        for (String p : COMMAND_KEY_PREFIXES) if (key.startsWith(p)) return true;
        return false;
    }

    public synchronized void open(long nowMs, long windowMs) {
        lines.clear();
        otherLines.clear();
        open = true;
        from = nowMs;
        until = nowMs + windowMs;
    }

    public synchronized void offer(String text, boolean isSystem, long nowMs) {
        offer(text, isSystem, true, nowMs);
    }

    public synchronized void offer(String text, boolean isSystem, boolean isCommandFeedback, long nowMs) {
        if (!open || !isSystem || nowMs < from || nowMs > until) return;
        (isCommandFeedback ? lines : otherLines).add(text);
    }

    public synchronized Result closeResult() {
        open = false;
        Result r = new Result(List.copyOf(lines), List.copyOf(otherLines));
        lines.clear();
        otherLines.clear();
        return r;
    }

    public synchronized List<String> close() {
        return closeResult().command();
    }
}
