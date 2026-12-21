package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

public class LinksTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void plainFoldersPass() throws Exception {
        Path b = tmp.getRoot().toPath();
        Files.createDirectories(b.resolve("a/b"));
        Links.requireNone(b, b.resolve("a/b/c.txt"));
    }

    @Test(expected = WorkbenchException.class) public void aLinkedFolderIsRefused() throws Exception {
        Path b = tmp.getRoot().toPath();
        Path elsewhere = tmp.newFolder("elsewhere").toPath();
        Files.createDirectories(b.resolve("server"));
        Files.createSymbolicLink(b.resolve("server/plugins"), elsewhere);
        Links.requireNone(b, b.resolve("server/plugins/x.jar"));
    }

    @Test(expected = WorkbenchException.class) public void aLinkedFileIsRefused() throws Exception {
        Path b = tmp.getRoot().toPath();
        Path secret = tmp.newFile("secret.txt").toPath();
        Files.createDirectories(b.resolve("server"));
        Files.createSymbolicLink(b.resolve("server/server.properties"), secret);
        Links.requireNone(b, b.resolve("server/server.properties"));
    }

    @Test(expected = WorkbenchException.class) public void outsideTheBaseIsRefused() throws Exception {
        Links.requireNone(tmp.getRoot().toPath().resolve("a"), tmp.getRoot().toPath().resolve("b"));
    }
}
