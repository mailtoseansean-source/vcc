package dev.valeria.vcc.core.safety;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class SettingsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void autoApproveDefaultsToOn() {
        Settings s = Settings.load(tmp.getRoot().toPath().resolve("missing/settings.json"));
        assertTrue(s.autoApprove());
    }

    @Test
    public void savedValueSurvivesReload() throws Exception {
        Path f = tmp.getRoot().toPath().resolve("vcc/settings.json");
        Settings s = Settings.load(f);
        s.setAutoApprove(false);
        assertTrue(Files.isRegularFile(f));
        assertFalse(Settings.load(f).autoApprove());
        s.setAutoApprove(true);
        assertTrue(Settings.load(f).autoApprove());
    }

    @Test
    public void corruptFileFallsBackToDefaults() throws Exception {
        Path f = tmp.getRoot().toPath().resolve("settings.json");
        Files.writeString(f, "{not json");
        assertTrue(Settings.load(f).autoApprove());
    }
}
