package dev.valeria.vcc.client;

import dev.valeria.vcc.core.safety.FeedbackCollector;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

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

    /** @param commandFeedback true when the message is vanilla command output (a commands.* translation) */
    public void add(String text, boolean system, boolean overlay, boolean commandFeedback) {
        String kind = overlay ? "actionbar" : system ? "system" : "chat";
        synchronized (lines) {
            lines.addLast(new Line(Instant.now(), kind, text));
            while (lines.size() > capacity) lines.pollFirst();
        }
        if (!overlay) feedback.offer(text, system, commandFeedback, System.currentTimeMillis());
    }

    /** The first translation key in the component tree (the message itself, then its siblings), or null. */
    public static String firstTranslationKey(Component c) {
        if (c.getContents() instanceof TranslatableContents t) return t.getKey();
        for (Component sib : c.getSiblings()) {
            String k = firstTranslationKey(sib);
            if (k != null) return k;
        }
        return null;
    }

    public List<Line> last(int n) {
        synchronized (lines) {
            List<Line> all = new ArrayList<>(lines);
            return all.subList(Math.max(0, all.size() - n), all.size());
        }
    }
}
