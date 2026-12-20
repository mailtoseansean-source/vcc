package dev.valeria.vcc.core.safety;

import java.util.ArrayList;
import java.util.List;

/** Collects system/game messages that arrive in a time window after a command is sent. Player chat is ignored. */
public final class FeedbackCollector {
    private boolean open;
    private long from;
    private long until;
    private final List<String> lines = new ArrayList<>();

    public synchronized void open(long nowMs, long windowMs) {
        lines.clear();
        open = true;
        from = nowMs;
        until = nowMs + windowMs;
    }

    public synchronized void offer(String text, boolean isSystem, long nowMs) {
        if (!open || !isSystem || nowMs < from || nowMs > until) return;
        lines.add(text);
    }

    public synchronized List<String> close() {
        open = false;
        List<String> out = List.copyOf(lines);
        lines.clear();
        return out;
    }
}
