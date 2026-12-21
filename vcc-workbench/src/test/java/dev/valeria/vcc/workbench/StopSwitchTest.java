package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;

import static org.junit.Assert.*;

public class StopSwitchTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void offWithoutStopFile() {
        assertFalse(new StopSwitch(tmp.getRoot().toPath()).isOn());
        assertTrue(new StopSwitch(tmp.getRoot().toPath()).blockReason().isEmpty());
    }

    @Test public void onWhenSeanCreatesTheStopFile() throws Exception {
        Files.writeString(tmp.getRoot().toPath().resolve("STOP"), "");
        StopSwitch s = new StopSwitch(tmp.getRoot().toPath());
        assertTrue(s.isOn());
        assertEquals("Emergency stop is on. Delete VCC\\STOP to resume.", s.blockReason().orElseThrow());
    }

    @Test public void stopTxtFromExplorerAlsoCounts() throws Exception {
        Files.writeString(tmp.getRoot().toPath().resolve("STOP.txt"), "");
        assertTrue(new StopSwitch(tmp.getRoot().toPath()).isOn());
        Files.writeString(tmp.getRoot().toPath().resolve("stop.TXT"), "");
        Files.delete(tmp.getRoot().toPath().resolve("STOP.txt"));
        assertTrue(new StopSwitch(tmp.getRoot().toPath()).isOn());
    }

    @Test public void unrelatedFilesDontCount() throws Exception {
        Files.writeString(tmp.getRoot().toPath().resolve("STOPWATCH.txt"), "");
        assertFalse(new StopSwitch(tmp.getRoot().toPath()).isOn());
    }

    @Test public void turnOnWritesTheFileWithTheReason() throws Exception {
        StopSwitch s = new StopSwitch(tmp.getRoot().toPath());
        s.turnOn("runaway build");
        assertTrue(s.isOn());
        assertTrue(Files.readString(tmp.getRoot().toPath().resolve("STOP")).contains("runaway build"));
    }

    @Test public void actsAsStoppedWhenItCantCheck() {
        assertTrue(new StopSwitch(tmp.getRoot().toPath().resolve("missing-folder")).isOn());
    }
}
