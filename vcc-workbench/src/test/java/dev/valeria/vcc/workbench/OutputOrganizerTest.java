package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.Assert.*;

public class OutputOrganizerTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final Instant WHEN = Instant.parse("2026-12-20T22:30:05Z");
    private static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");

    private Path project(Path root) throws Exception {
        Path p = root.resolve("source/vcc");
        Files.createDirectories(p.resolve("build/libs"));
        Files.createDirectories(p.resolve("sub/build/libs"));
        Files.createDirectories(p.resolve("sub/build/reports/tests/test"));
        Files.createDirectories(p.resolve("sub/build/test-results/test"));
        Files.writeString(p.resolve("gradle.properties"), "org.gradle.jvmargs=-Xmx2G\nversion=0.3.0\n");
        Files.writeString(p.resolve("build/libs/root.jar"), "r");
        Files.writeString(p.resolve("sub/build/libs/sub-0.3.0.jar"), "s");
        Files.writeString(p.resolve("sub/build/reports/tests/test/index.html"), "report");
        Files.writeString(p.resolve("sub/build/test-results/test/TEST-x.xml"), "<x/>");
        return p;
    }

    @Test public void copiesJarsAndTestResultsIntoVersionedFolders() throws Exception {
        Path root = tmp.getRoot().toPath();
        OutputOrganizer.Result r = OutputOrganizer.collect(root, project(root), "vcc", WHEN, ZONE);
        assertEquals(root.resolve("builds/vcc/0.3.0-20261220-143005"), r.builds());
        assertTrue(Files.exists(r.builds().resolve("root.jar")));
        assertTrue(Files.exists(r.builds().resolve("sub-0.3.0.jar")));
        assertEquals(root.resolve("test-results/vcc/20261220-143005"), r.testResults());
        assertTrue(Files.exists(r.testResults().resolve("sub/reports/tests/test/index.html")));
        assertTrue(Files.exists(r.testResults().resolve("sub/test-results/test/TEST-x.xml")));
    }

    @Test public void neverOverwritesAnEarlierBuild() throws Exception {
        Path root = tmp.getRoot().toPath();
        Path p = project(root);
        OutputOrganizer.Result first = OutputOrganizer.collect(root, p, "vcc", WHEN, ZONE);
        Files.writeString(p.resolve("build/libs/root.jar"), "changed");
        OutputOrganizer.Result second = OutputOrganizer.collect(root, p, "vcc", WHEN, ZONE);
        assertNotEquals(first.builds(), second.builds());
        assertEquals("r", Files.readString(first.builds().resolve("root.jar")));
        assertEquals("changed", Files.readString(second.builds().resolve("root.jar")));
    }

    @Test public void unversionedWithoutAVersionLine() throws Exception {
        Path root = tmp.getRoot().toPath();
        Path p = root.resolve("mods/x");
        Files.createDirectories(p.resolve("build/libs"));
        Files.writeString(p.resolve("build/libs/x.jar"), "x");
        assertEquals(root.resolve("builds/x/unversioned-20261220-143005"),
                OutputOrganizer.collect(root, p, "x", WHEN, ZONE).builds());
    }

    @Test public void skipsLinksInTheProjectsBuildFolder() throws Exception {
        org.junit.Assume.assumeFalse(System.getProperty("os.name").startsWith("Windows"));
        Path root = tmp.getRoot().toPath();
        Path p = project(root);
        Path secret = root.resolve("personal.txt");
        Files.writeString(secret, "private");
        Files.createSymbolicLink(p.resolve("build/libs/steal.jar"), secret);
        Path outside = root.resolve("outside-dir");
        Files.createDirectories(outside);
        Files.writeString(outside.resolve("TEST-secret.xml"), "private");
        Files.createSymbolicLink(p.resolve("build/test-results"), outside);
        OutputOrganizer.Result r = OutputOrganizer.collect(root, p, "vcc", WHEN, ZONE);
        assertFalse(Files.exists(r.builds().resolve("steal.jar")));
        assertTrue(Files.exists(r.builds().resolve("root.jar")));
        assertFalse(Files.exists(r.testResults().resolve("root/test-results/TEST-secret.xml")));
        assertTrue(r.skipped() >= 1);
    }

    @Test public void skipsReportFilesOverTheSizeCap() throws Exception {
        Path root = tmp.getRoot().toPath();
        Path p = project(root);
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(p.resolve("sub/build/test-results/test/huge.xml").toFile(), "rw")) {
            f.setLength(OutputOrganizer.MAX_REPORT_FILE + 1);
        }
        OutputOrganizer.Result r = OutputOrganizer.collect(root, p, "vcc", WHEN, ZONE);
        assertFalse(Files.exists(r.testResults().resolve("sub/test-results/test/huge.xml")));
        assertTrue(Files.exists(r.testResults().resolve("sub/test-results/test/TEST-x.xml")));
        assertEquals(1, r.skipped());
    }
}
