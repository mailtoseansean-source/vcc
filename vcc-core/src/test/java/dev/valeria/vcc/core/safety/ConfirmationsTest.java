package dev.valeria.vcc.core.safety;

import org.junit.Test;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class ConfirmationsTest {
    @Test
    public void allowResolvesTrue() throws Exception {
        Confirmations c = new Confirmations(Duration.ofSeconds(60));
        Confirmations.Pending p = c.create("/fill 0 0 0 1 1 1 stone");
        assertTrue(p.id().matches("[a-z]{6}"));
        assertEquals("/fill 0 0 0 1 1 1 stone", p.summary());
        assertTrue(c.resolve(p.id(), true));
        assertTrue(p.decision().get(1, TimeUnit.SECONDS));
    }

    @Test
    public void denyResolvesFalse() throws Exception {
        Confirmations c = new Confirmations(Duration.ofSeconds(60));
        Confirmations.Pending p = c.create("x");
        assertTrue(c.resolve(p.id(), false));
        assertFalse(p.decision().get(1, TimeUnit.SECONDS));
    }

    @Test
    public void timeoutResolvesFalse() throws Exception {
        Confirmations c = new Confirmations(Duration.ofMillis(100));
        Confirmations.Pending p = c.create("x");
        assertFalse(p.decision().get(2, TimeUnit.SECONDS));
        assertFalse("a timed-out prompt can't be allowed later", c.resolve(p.id(), true));
    }

    @Test
    public void unknownIdIsRejected() {
        Confirmations c = new Confirmations(Duration.ofSeconds(60));
        assertFalse(c.resolve("zzzzzz", true));
    }

    @Test
    public void secondResolveIsRejected() {
        Confirmations c = new Confirmations(Duration.ofSeconds(60));
        Confirmations.Pending p = c.create("x");
        assertTrue(c.resolve(p.id(), false));
        assertFalse(c.resolve(p.id(), true));
    }

    @Test
    public void denyAllCancelsEverything() throws Exception {
        Confirmations c = new Confirmations(Duration.ofSeconds(60));
        Confirmations.Pending a = c.create("a");
        Confirmations.Pending b = c.create("b");
        assertNotEquals(a.id(), b.id());
        c.denyAll();
        assertFalse(a.decision().get(1, TimeUnit.SECONDS));
        assertFalse(b.decision().get(1, TimeUnit.SECONDS));
    }
}
