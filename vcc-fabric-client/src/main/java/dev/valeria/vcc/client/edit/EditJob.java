package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.edit.Journal;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** A queue of small steps that run on the server thread, a few per tick, so the game never freezes. */
public final class EditJob {
    @FunctionalInterface
    public interface Action {
        void run(ServerLevel level) throws Exception;
    }

    /** weight: rough block count, used for the progress bar. */
    public record Step(String phase, long weight, Action action) {}

    public record Result(Journal.Status status, int stepsDone, int stepsTotal, String message) {}

    final String opId;
    final String label;
    final ServerLevel level;
    final Journal journal;
    /** An undo marks its op UNDONE when it finishes, and leaves the op alone otherwise so it can be retried. */
    final boolean undo;
    final List<Step> steps;
    final long totalWeight;
    final CompletableFuture<Result> done = new CompletableFuture<>();
    int next;
    long weightDone;
    volatile boolean cancelRequested;

    public EditJob(String opId, String label, ServerLevel level, Journal journal, List<Step> steps) {
        this(opId, label, level, journal, steps, false);
    }

    public EditJob(String opId, String label, ServerLevel level, Journal journal, List<Step> steps, boolean undo) {
        this.undo = undo;
        this.opId = opId;
        this.label = label;
        this.level = level;
        this.journal = journal;
        this.steps = List.copyOf(steps);
        long w = 0;
        for (Step s : steps) w += Math.max(1, s.weight());
        this.totalWeight = Math.max(1, w);
    }

    public String opId() { return opId; }
    public CompletableFuture<Result> done() { return done; }

    public int percent() {
        return (int) Math.min(100, weightDone * 100 / totalWeight);
    }

    public String phase() {
        return next < steps.size() ? steps.get(next).phase() : "finished";
    }
}
