package dev.valeria.vcc.client;

import dev.valeria.vcc.core.safety.FeedbackCollector;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** The last 100 chat lines, tagged system/chat/actionbar. Also feeds run_command's feedback window. */
public final class MessageLog {
    public record Line(Instant ts, String kind, String text) {}

    private final int capacity;
    private final Deque<Line> lines = new ArrayDeque<>();
    private final FeedbackCollector feedback = new FeedbackCollector();

    public MessageLog(int capacity) {
        this.capacity = capacity;
    }

    public FeedbackCollector feedback() {
        return feedback;
    }

    public void add(String text, boolean system, boolean overlay) {
        String kind = overlay ? "actionbar" : system ? "system" : "chat";
        synchronized (lines) {
            lines.addLast(new Line(Instant.now(), kind, text));
            while (lines.size() > capacity) lines.pollFirst();
        }
        if (!overlay) feedback.offer(text, system, System.currentTimeMillis());
    }

    public List<Line> last(int n) {
        synchronized (lines) {
            List<Line> all = new ArrayList<>(lines);
            return all.subList(Math.max(0, all.size() - n), all.size());
        }
    }
}
