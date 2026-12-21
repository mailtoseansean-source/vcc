package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class GradlePinsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Path project() throws Exception {
        Path p = tmp.newFolder("p").toPath();
        Files.createDirectories(p.resolve("gradle/wrapper"));
        Files.writeString(p.resolve(GradlePins.PROPS), "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.9.4-bin.zip\n");
        return p;
    }

    @Test public void unpinnedProjectsSayWhatIsMissing() throws Exception {
        Path p = project();
        assertEquals(2, GradlePins.missing(tmp.getRoot().toPath(), p).size());
        GradlePins.pinWrapper(tmp.getRoot().toPath(), p, "a".repeat(64));
        assertEquals(1, GradlePins.missing(tmp.getRoot().toPath(), p).size());
        Files.writeString(p.resolve(GradlePins.METADATA), "<verification-metadata/>");
        assertTrue(GradlePins.missing(tmp.getRoot().toPath(), p).isEmpty());
        assertTrue(Files.readString(p.resolve(GradlePins.PROPS)).contains("distributionUrl="));
    }

    @Test public void onlyGradleOrgDistributionsArePinned() throws Exception {
        assertEquals("https://services.gradle.org/distributions/gradle-9.9.4-bin.zip.sha256",
                GradlePins.checksumUrl("https://services.gradle.org/distributions/gradle-9.9.4-bin.zip").toString());
        for (String bad : new String[]{"http://services.gradle.org/distributions/gradle-9.9.4-bin.zip", "https://evil.example/gradle-9.9.4-bin.zip",
                "https://services.gradle.org/distributions/../x.zip", null}) {
            try {
                GradlePins.checksumUrl(bad);
                fail("accepted " + bad);
            } catch (WorkbenchException expected) {
                // refused
            }
        }
    }
}
