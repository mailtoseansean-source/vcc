package dev.valeria.vcc.core.auth;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class TokenStoreTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void createsThenReuses() throws Exception {
        Path file = tmp.getRoot().toPath().resolve("config/vcc/token");
        TokenStore first = TokenStore.loadOrCreate(file);
        String written = Files.readString(file).trim();
        assertEquals(43, written.length());
        assertTrue(written.matches("[A-Za-z0-9_-]{43}"));
        TokenStore second = TokenStore.loadOrCreate(file);
        assertTrue(second.matches(written));
        assertTrue(first.matches(written));
        assertFalse(second.matches("wrong"));
        assertFalse(second.matches(null));
        assertEquals(file, second.file());
    }

    @Test
    public void replacesAMalformedToken() throws Exception {
        Path file = tmp.getRoot().toPath().resolve("token");
        Files.writeString(file, "short");
        TokenStore.loadOrCreate(file);
        assertEquals(43, Files.readString(file).trim().length());
    }

    @Test
    public void twoStoresGetDifferentTokens() throws Exception {
        TokenStore.loadOrCreate(tmp.getRoot().toPath().resolve("a"));
        TokenStore.loadOrCreate(tmp.getRoot().toPath().resolve("b"));
        assertNotEquals(Files.readString(tmp.getRoot().toPath().resolve("a")), Files.readString(tmp.getRoot().toPath().resolve("b")));
    }
}
