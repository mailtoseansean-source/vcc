package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.edit.Journal;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Runs one edit job at a time on the integrated server, within a time budget per tick. End/stop cancels it. */
public final class EditEngine {
    private static final long BUDGET_NANOS = 20_000_000L;
    private static volatile EditJob current;
    private static VccContext ctx;

    private EditEngine() {}

    public static void register(VccContext context) {
        ctx = context;
        ServerTickEvents.END_SERVER_TICK.register(server -> tick());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            EditJob j = current;
            if (j != null) finish(j, Journal.Status.CANCELLED, "The world closed during the edit.");
        });
    }

    public static EditJob current() {
        return current;
    }

    /** Starts the job, or throws if another edit is still running. Any thread. */
    public static synchronized void start(EditJob job) {
        if (current != null) throw new IllegalStateException("Another edit (" + current.opId + ", " + current.percent() + "%) is still running. Wait, or call job_status.");
        current = job;
    }

    private static void tick() {
        EditJob j = current;
        if (j == null) return;
        if (ctx.safety.stopped() || j.cancelRequested) {
            finish(j, Journal.Status.CANCELLED, "Stopped by the emergency stop after " + j.next + " of " + j.steps.size() + " steps. Undo " + j.opId + " puts back what changed.");
            return;
        }
        long start = System.nanoTime();
        try {
            while (j.next < j.steps.size() && System.nanoTime() - start < BUDGET_NANOS) {
                EditJob.Step s = j.steps.get(j.next);
                s.action().run(j.level);
                j.next++;
                j.weightDone += Math.max(1, s.weight());
            }
        } catch (Exception e) {
            finish(j, Journal.Status.FAILED, "Failed at step " + (j.next + 1) + " (" + j.steps.get(j.next).phase() + "): " + e.getMessage()
                    + ". Undo " + j.opId + " puts back what changed.");
            return;
        }
        if (j.next >= j.steps.size()) {
            finish(j, Journal.Status.DONE, "Done.");
        } else if (j.next % 4 == 0) {
            progress("VCC: " + j.label + " " + j.percent() + "%");
        }
    }

    private static synchronized void finish(EditJob j, Journal.Status status, String message) {
        if (current == j) current = null;
        try {
            if (!j.undo) j.journal.finish(j.opId, status, j.steps.size());
            else if (status == Journal.Status.DONE) j.journal.finish(j.opId, Journal.Status.UNDONE, j.steps.size());
        } catch (Exception ignored) {
            // the journal is best effort; the backup files are still there
        }
        progress(status == Journal.Status.DONE ? "VCC: " + j.label + " done" : "VCC: " + j.label + " " + status.name().toLowerCase());
        Minecraft mc = Minecraft.getInstance();
        if (status != Journal.Status.DONE) {
            mc.execute(() -> {
                if (mc.gui != null) mc.gui.getChat().addMessage(Component.literal("[VCC] " + j.label + ": " + message).withStyle(ChatFormatting.YELLOW));
            });
        }
        j.done.complete(new EditJob.Result(status, j.next, j.steps.size(), message));
    }

    private static void progress(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.gui != null) mc.gui.setOverlayMessage(Component.literal(text), false);
        });
    }
}
