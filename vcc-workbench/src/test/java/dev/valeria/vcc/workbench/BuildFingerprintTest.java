package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class BuildFingerprintTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Path project() throws Exception {
        Path p = tmp.newFolder("proj").toPath();
        for (String f : new String[]{"build.gradle", "settings.gradle", "gradle.properties", "gradlew", "gradlew.bat",
                "gradle/wrapper/gradle-wrapper.properties", "gradle/libs.versions.toml", "buildSrc/src/main/groovy/X.groovy",
                "sub/build.gradle.kts", "src/main/java/A.java", "build/libs/a.jar", ".gradle/cache.bin"}) {
            Files.createDirectories(p.resolve(f).getParent());
            Files.writeString(p.resolve(f), f);
        }
        return p;
    }

    @Test public void coversBuildFilesOnly() throws Exception {
        Map<String, String> files = BuildFingerprint.files(project());
        assertEquals(Set.of("build.gradle", "settings.gradle", "gradle.properties", "gradlew", "gradlew.bat",
                "gradle/wrapper/gradle-wrapper.properties", "gradle/libs.versions.toml",
                "buildSrc/src/main/groovy/X.groovy", "sub/build.gradle.kts"), files.keySet());
    }

    @Test public void oneByteChangesTheHash() throws Exception {
        Path p = project();
        String before = BuildFingerprint.hash(BuildFingerprint.files(p));
        Files.writeString(p.resolve("build.gradle"), "build.gradle ");
        assertNotEquals(before, BuildFingerprint.hash(BuildFingerprint.files(p)));
    }

    @Test public void sourceChangesDontChangeTheHash() throws Exception {
        Path p = project();
        String before = BuildFingerprint.hash(BuildFingerprint.files(p));
        Files.writeString(p.resolve("src/main/java/A.java"), "changed");
        assertEquals(before, BuildFingerprint.hash(BuildFingerprint.files(p)));
    }

    @Test public void changedFilesAreListed() throws Exception {
        Path p = project();
        Map<String, String> old = BuildFingerprint.files(p);
        Files.writeString(p.resolve("gradlew.bat"), "evil");
        Files.writeString(p.resolve("extra.gradle"), "new");
        assertEquals(Set.of("gradlew.bat", "extra.gradle"), BuildFingerprint.changed(old, BuildFingerprint.files(p)));
    }
}
