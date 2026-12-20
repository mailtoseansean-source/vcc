package dev.valeria.vcc.core.safety;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class FeedbackCollectorTest {
    @Test
    public void keepsOnlySystemLinesInsideTheWindow() {
        FeedbackCollector f = new FeedbackCollector();
        f.offer("before open", true, 900);
        f.open(1000, 1500);
        f.offer("<Steve> hi", false, 1100);
        f.offer("Seed: [42]", true, 1200);
        f.offer("Teleported Sean", true, 2500);
        f.offer("too late", true, 2501);
        assertEquals(List.of("Seed: [42]", "Teleported Sean"), f.close());
    }

    @Test
    public void closeResets() {
        FeedbackCollector f = new FeedbackCollector();
        f.open(0, 100);
        f.offer("a", true, 10);
        f.close();
        f.offer("b", true, 20);
        assertEquals(List.of(), f.close());
    }

    // Review I7: only vanilla command feedback counts; other system lines are reported apart.
    @Test
    public void separatesCommandFeedbackFromOtherSystemLines() {
        FeedbackCollector f = new FeedbackCollector();
        f.open(0, 1500);
        f.offer("Changed the block at 1, 2, 3", true, true, 100);
        f.offer("[Server] <Steve> Unknown or incomplete command lol", true, false, 200);
        f.offer("<Alex> hi", false, false, 300);
        FeedbackCollector.Result r = f.closeResult();
        assertEquals(List.of("Changed the block at 1, 2, 3"), r.command());
        assertEquals(List.of("[Server] <Steve> Unknown or incomplete command lol"), r.other());
    }

    @Test
    public void commandKeys() {
        assertTrue(FeedbackCollector.isCommandKey("commands.setblock.success"));
        assertTrue(FeedbackCollector.isCommandKey("command.unknown.command"));
        assertTrue(FeedbackCollector.isCommandKey("argument.block.id.invalid"));
        assertTrue(FeedbackCollector.isCommandKey("parsing.int.expected"));
        assertTrue(FeedbackCollector.isCommandKey("permissions.requires.player"));
        assertFalse(FeedbackCollector.isCommandKey("chat.type.text"));
        assertFalse(FeedbackCollector.isCommandKey("multiplayer.player.joined"));
        assertFalse(FeedbackCollector.isCommandKey(null));
    }
}
