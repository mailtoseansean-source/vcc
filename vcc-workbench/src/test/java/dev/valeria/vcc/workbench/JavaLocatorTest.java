package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.*;

public class JavaLocatorTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Path jdk(Path parent, String name, String version) throws Exception {
        Path home = parent.resolve(name);
        Files.createDirectories(home.resolve("bin"));
        Files.writeString(home.resolve("bin").resolve(JavaLocator.javaExe()), "");
        Files.writeString(home.resolve("release"), "JAVA_VERSION=\"" + version + "\"\n");
        return home;
    }

    @Test public void picksTheNewest21AndIgnores25() throws Exception {
        Path adoptium = tmp.newFolder("Eclipse Adoptium").toPath();
        jdk(adoptium, "jdk-21.0.9.10-hotspot", "21.0.9");
        Path best = jdk(adoptium, "jdk-21.0.13.10002-hotspot", "21.0.13.1");
        jdk(adoptium, "jdk-25.0.5.10002-hotspot", "25.0.5");
        assertEquals(Optional.of(best), JavaLocator.find21(Optional.empty(), List.of(adoptium)));
    }

    @Test public void emptyWhenOnly25Exists() throws Exception {
        Path java = tmp.newFolder("Java").toPath();
        jdk(java, "jdk-25", "25.0.1");
        assertTrue(JavaLocator.find21(Optional.empty(), List.of(java)).isEmpty());
    }

    @Test public void overrideMustReallyBe21() throws Exception {
        Path dir = tmp.newFolder("x").toPath();
        Path j21 = jdk(dir, "anything", "21.0.13.1");
        Path j25 = jdk(dir, "other", "25.0.5");
        assertEquals(Optional.of(j21), JavaLocator.find21(Optional.of(j21), List.of()));
        assertTrue(JavaLocator.find21(Optional.of(j25), List.of()).isEmpty());
    }

    @Test public void ignoresFoldersWithoutAJavaExecutable() throws Exception {
        Path dir = tmp.newFolder("y").toPath();
        Files.createDirectories(dir.resolve("jdk-21.0.13-broken"));
        assertTrue(JavaLocator.find21(Optional.empty(), List.of(dir)).isEmpty());
    }
}
