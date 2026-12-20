package dev.valeria.vcc.core.safety;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Allow/Deny prompts. Each has a random 6-letter id; unanswered prompts become Deny after the timeout. */
public final class Confirmations {
    public record Pending(String id, String summary, CompletableFuture<Boolean> decision) {}

    private final Duration timeout;
    private final Map<String, Pending> open = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public Confirmations(Duration timeout) {
        this.timeout = timeout;
    }

    public Pending create(String summary) {
        String id;
        do {
            StringBuilder b = new StringBuilder(6);
            for (int i = 0; i < 6; i++) b.append((char) ('a' + random.nextInt(26)));
            id = b.toString();
        } while (open.containsKey(id));
        CompletableFuture<Boolean> f = new CompletableFuture<Boolean>()
                .completeOnTimeout(false, timeout.toMillis(), TimeUnit.MILLISECONDS);
        Pending p = new Pending(id, summary, f);
        open.put(id, p);
        String key = id;
        f.whenComplete((v, e) -> open.remove(key));
        return p;
    }

    /** Returns false when the id is unknown, already answered, or timed out. */
    public boolean resolve(String id, boolean allow) {
        Pending p = id == null ? null : open.remove(id.trim().toLowerCase());
        return p != null && p.decision().complete(allow);
    }

    /** Denies every open prompt (emergency stop). */
    public void denyAll() {
        for (Pending p : open.values()) p.decision().complete(false);
        open.clear();
    }
}
