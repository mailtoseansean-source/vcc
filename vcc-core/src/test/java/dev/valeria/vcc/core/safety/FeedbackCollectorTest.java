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
}
