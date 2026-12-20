package dev.valeria.vcc.core.edit;

import dev.valeria.vcc.core.world.Box;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Path;

import static org.junit.Assert.*;

public class JournalTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void opsGetIncreasingIdsAndSurviveReload() throws Exception {
        Path dir = tmp.getRoot().toPath().resolve("world/vcc-backups");
        Journal j = Journal.load(dir);
        Journal.Op a = j.begin("paste", "minecraft:overworld", Box.of(0, 60, 0, 10, 70, 10), "castle at 0 60 0");
        Journal.Op b = j.begin("blend", "minecraft:overworld", Box.of(-5, 55, -5, 15, 70, 15), "blend around castle");
        assertEquals("op-1", a.id());
        assertEquals("op-2", b.id());
        j.finish(a.id(), Journal.Status.DONE, 4);
        Journal again = Journal.load(dir);
        assertEquals(2, again.list().size());
        assertEquals(Journal.Status.DONE, again.get("op-1").status());
        assertEquals(4, again.get("op-1").pieces());
        assertEquals("a RUNNING op left by a closed game reloads as CANCELLED", Journal.Status.CANCELLED, again.get("op-2").status());
        assertEquals(Box.of(0, 60, 0, 10, 70, 10), again.get("op-1").box());
        assertEquals("op-3", again.begin("clear", "minecraft:overworld", Box.of(0, 0, 0, 1, 1, 1), "x").id());
    }

    @Test
    public void backupFolderIsPerOp() throws Exception {
        Journal j = Journal.load(tmp.getRoot().toPath());
        Journal.Op a = j.begin("paste", "minecraft:overworld", Box.of(0, 0, 0, 1, 1, 1), "x");
        assertEquals(tmp.getRoot().toPath().resolve("op-1"), j.backupDir(a.id()));
    }

    @Test
    public void lastUndoableSkipsUndoneOps() throws Exception {
        Journal j = Journal.load(tmp.getRoot().toPath());
        Journal.Op a = j.begin("paste", "d", Box.of(0, 0, 0, 1, 1, 1), "a");
        j.finish(a.id(), Journal.Status.DONE, 1);
        Journal.Op b = j.begin("blend", "d", Box.of(0, 0, 0, 1, 1, 1), "b");
        j.finish(b.id(), Journal.Status.CANCELLED, 1);
        assertEquals("op-2", j.lastUndoable().id());
        j.finish(b.id(), Journal.Status.UNDONE, 1);
        assertEquals("op-1", j.lastUndoable().id());
    }

    @Test
    public void corruptJournalStartsFresh() throws Exception {
        java.nio.file.Files.writeString(tmp.getRoot().toPath().resolve("journal.json"), "{bad");
        assertEquals(0, Journal.load(tmp.getRoot().toPath()).list().size());
    }

    // Review 5: an op left RUNNING by a crash must stay undoable.
    @Test
    public void runningOpsBecomeCancelledOnLoad() throws Exception {
        Path dir = tmp.getRoot().toPath().resolve("crash");
        Journal j = Journal.load(dir);
        j.begin("place", "d", Box.of(0, 0, 0, 1, 1, 1), "x");
        Journal again = Journal.load(dir);
        assertEquals(Journal.Status.CANCELLED, again.get("op-1").status());
        assertEquals("op-1", again.lastUndoable().id());
    }
}
