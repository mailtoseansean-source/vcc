package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class SafeFilesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void readsAndWritesPlainFiles() throws Exception {
        Path b = tmp.getRoot().toPath();
        SafeFiles.write(b, b.resolve("a.txt"), "hi");
        assertEquals("hi", SafeFiles.read(b, b.resolve("a.txt")));
    }

    @Test(expected = WorkbenchException.class) public void wontWriteThroughALinkedFile() throws Exception {
        Path b = tmp.getRoot().toPath();
        Path secret = tmp.newFile("secret").toPath();
        Files.createDirectories(b.resolve("srv"));
        Files.createSymbolicLink(b.resolve("srv/server.properties"), secret);
        SafeFiles.write(b, b.resolve("srv/server.properties"), "x");
    }

    @Test(expected = WorkbenchException.class) public void wontReadHugeFiles() throws Exception {
        Path b = tmp.getRoot().toPath();
        Files.write(b.resolve("big"), new byte[(int) SafeFiles.MAX_READ + 10]);
        SafeFiles.read(b, b.resolve("big"));
    }

    @Test public void cleanRemovesEscapesAndControls() {
        assertEquals("red text\nnext\tline", SafeFiles.clean("\u001b[31mred\u001b[0m text\r\nnext\tline\u0007"));
        assertEquals("abc", SafeFiles.clean("a\u202eb\u0000c"));
        assertEquals("ab", SafeFiles.clean("a\u200b\u2028\u202a\u200eb"));
        assertEquals("ok", SafeFiles.clean("o\udb40\udc41k")); // a Unicode tag character
        assertEquals("ok\ud83d\ude00", SafeFiles.clean("ok\ud83d\ude00")); // ordinary emoji stays
    }
}
