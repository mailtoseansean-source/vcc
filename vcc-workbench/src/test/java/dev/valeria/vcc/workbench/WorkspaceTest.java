package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public class WorkspaceTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws() throws Exception {
        return new Workspace(tmp.getRoot().toPath());
    }

    @Test public void resolvesPathsInsideTheRoot() throws Exception {
        Path p = ws().resolve("mods/a");
        assertEquals(tmp.getRoot().toPath().toRealPath().resolve("mods").resolve("a"), p);
    }

    @Test(expected = WorkbenchException.class) public void refusesParentEscape() throws Exception {
        ws().resolve("../outside");
    }

    @Test(expected = WorkbenchException.class) public void refusesSneakyParentEscape() throws Exception {
        ws().resolve("mods/../../outside");
    }

    @Test(expected = WorkbenchException.class) public void refusesAbsoluteUnixPath() throws Exception {
        ws().resolve("/etc/passwd");
    }

    @Test(expected = WorkbenchException.class) public void refusesAbsoluteWindowsPath() throws Exception {
        ws().resolve("C:\\Windows\\System32");
    }

    @Test(expected = WorkbenchException.class) public void refusesUncPath() throws Exception {
        ws().resolve("\\\\server\\share");
    }

    @Test(expected = WorkbenchException.class) public void refusesLinkPointingOutside() throws Exception {
        Path outside = tmp.newFolder("elsewhere").toPath();
        Path root = tmp.newFolder("root").toPath();
        Files.createSymbolicLink(root.resolve("link"), outside);
        new Workspace(root).resolve("link/file.txt");
    }

    @Test public void refusesWindowsTrickNames() throws Exception {
        for (String bad : new String[]{"mods/foo.", "mods/foo ", "mods/CON", "mods/nul.txt", "mods/a:b", "mods/COM1", "mods/x::$DATA",
                "C:foo", "\\\\?\\C:\\x", "\\\\.\\pipe\\x", "mods/~1"}) {
            try {
                ws().resolve(bad);
                fail("accepted " + bad);
            } catch (WorkbenchException expected) {
                // refused
            }
        }
        for (String bad : new String[]{"NUL", "con", "foo.", "...", "LPT9"}) {
            try {
                ws().projectDir(bad);
                fail("accepted project " + bad);
            } catch (WorkbenchException expected) {
                // refused
            }
        }
    }

    @Test public void initCreatesMissingLayoutFoldersAndKeepsFiles() throws Exception {
        Path root = tmp.getRoot().toPath();
        Files.createDirectories(root.resolve("mods"));
        Files.writeString(root.resolve("mods/keep.txt"), "mine");
        List<String> made = ws().init();
        assertFalse(made.contains("mods"));
        assertTrue(made.contains("plugins"));
        for (String name : Workspace.LAYOUT) assertTrue(name, Files.isDirectory(root.resolve(name)));
        assertEquals("mine", Files.readString(root.resolve("mods/keep.txt")));
    }

    @Test public void findsProjectsWithAWrapperScript() throws Exception {
        Path root = tmp.getRoot().toPath();
        Files.createDirectories(root.resolve("mods/good"));
        Files.writeString(root.resolve("mods/good/" + Workspace.wrapperName()), "");
        Files.createDirectories(root.resolve("plugins/nowrapper"));
        Workspace w = ws();
        assertEquals(root.toRealPath().resolve("mods/good"), w.projectDir("good"));
        assertEquals(1, w.projects().size());
    }

    @Test(expected = WorkbenchException.class) public void refusesProjectWithoutWrapper() throws Exception {
        Files.createDirectories(tmp.getRoot().toPath().resolve("plugins/nowrapper"));
        ws().projectDir("nowrapper");
    }

    @Test(expected = WorkbenchException.class) public void refusesProjectNameWithSlash() throws Exception {
        ws().projectDir("../mods");
    }
}
