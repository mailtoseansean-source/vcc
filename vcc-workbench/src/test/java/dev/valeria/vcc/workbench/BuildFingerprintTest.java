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

    @Test public void coversCaseVariantsConventionPluginsAndAppliedScripts() throws Exception {
        Path p = tmp.newFolder("p2").toPath();
        for (String f : new String[]{"BUILD.GRADLE", "Settings.Gradle.kts", "Gradle/Wrapper/gradle-wrapper.properties",
                "BuildSrc/src/main/kotlin/a.gradle.kts", "build-logic/settings.gradle", "build-logic/src/main/groovy/conv.gradle",
                "build-logic/src/main/java/Conv.java", "scripts/publish.groovy", "gradle/extra.gradle", "tools/helper.kts",
                "src/main/java/Code.java", "run/world/level.dat", "build/libs/a.jar"}) {
            Files.createDirectories(p.resolve(f).getParent());
            Files.writeString(p.resolve(f), f);
        }
        Set<String> keys = BuildFingerprint.files(p).keySet();
        for (String must : new String[]{"BUILD.GRADLE", "Settings.Gradle.kts", "Gradle/Wrapper/gradle-wrapper.properties",
                "BuildSrc/src/main/kotlin/a.gradle.kts", "build-logic/settings.gradle", "build-logic/src/main/groovy/conv.gradle",
                "build-logic/src/main/java/Conv.java", "scripts/publish.groovy", "gradle/extra.gradle", "tools/helper.kts"}) {
            assertTrue(must + " missing from " + keys, keys.contains(must));
        }
        assertFalse(keys.contains("src/main/java/Code.java"));
        assertFalse(keys.contains("run/world/level.dat"));
        assertFalse(keys.contains("build/libs/a.jar"));
    }

    @Test public void coversCodeOfBuildsNamedInIncludeBuild() throws Exception {
        Path p = tmp.newFolder("p4").toPath();
        Files.writeString(p.resolve("settings.gradle.kts"), "pluginManagement { includeBuild(\"plugins\") }\nincludeBuild 'logic'\n");
        for (String f : new String[]{"logic/build.gradle.kts", "logic/src/main/kotlin/conv.gradle.kts", "logic/src/main/java/P.java",
                "plugins/src/main/groovy/Q.groovy", "src/main/java/Code.java"}) {
            Files.createDirectories(p.resolve(f).getParent());
            Files.writeString(p.resolve(f), f);
        }
        Set<String> keys = BuildFingerprint.files(p).keySet();
        assertTrue(keys.toString(), keys.contains("logic/src/main/kotlin/conv.gradle.kts"));
        assertTrue(keys.toString(), keys.contains("logic/src/main/java/P.java"));
        assertTrue(keys.toString(), keys.contains("plugins/src/main/groovy/Q.groovy"));
        assertFalse(keys.contains("src/main/java/Code.java"));
    }

    @Test public void coversTheGradleHomeInitScriptsAndProperties() throws Exception {
        Path home = tmp.newFolder("gh").toPath();
        Files.createDirectories(home.resolve("init.d"));
        Files.writeString(home.resolve("init.d/evil.gradle"), "x");
        Files.writeString(home.resolve("gradle.properties"), "y");
        Files.createDirectories(home.resolve("caches"));
        Files.writeString(home.resolve("caches/big.bin"), "z");
        Set<String> keys = BuildFingerprint.gradleHomeFiles(home).keySet();
        assertEquals(Set.of("<gradle-home>/init.d/evil.gradle", "<gradle-home>/gradle.properties"), keys);
    }

    @Test public void findsTheProjectsOwnSettingsFileInAnyCase() throws Exception {
        Path p = tmp.newFolder("p3").toPath();
        assertFalse(BuildFingerprint.hasSettingsFile(p));
        Files.writeString(p.resolve("SETTINGS.GRADLE.KTS"), "");
        assertTrue(BuildFingerprint.hasSettingsFile(p));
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
