package dev.valeria.vcc.workbench;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

public class BackupsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private Path root;
    private Instant now = Instant.parse("2026-12-22T01:00:00Z");
    private Backups b;

    @Before public void setUp() throws Exception {
        root = tmp.getRoot().toPath().toRealPath();
        new Workspace(root).init();
        b = backups(Settings.DEFAULTS);
    }

    private Backups backups(Settings s) {
        return new Backups(root, s, new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId z) { return this; }
            @Override public Instant instant() { return now = now.plusSeconds(1); }
        }, () -> Long.MAX_VALUE);
    }

    private void put(String rel, String text) throws Exception {
        Path f = root.resolve(rel);
        Files.createDirectories(f.getParent());
        Files.writeString(f, text);
    }

    private String get(String rel) throws Exception {
        return Files.exists(root.resolve(rel)) ? Files.readString(root.resolve(rel)) : null;
    }

    private void project() throws Exception {
        put("plugins/hello/build.gradle", "v1");
        put("plugins/hello/settings.gradle", "s");
        put("plugins/hello/src/main/java/x/build/Tool.java", "a package called build is source");
        put("plugins/hello/src/main/resources/plugin.yml", "name: hello");
        put("plugins/hello/core/out", "a file, not a folder");
        put("plugins/hello/build/libs/hello.jar", "output");
        put("plugins/hello/.gradle/cache.bin", "cache");
        put("plugins/hello/core/build.gradle", "m");
        put("plugins/hello/core/build/x.class", "output");
    }

    @Test public void aProjectBackupHoldsSourcesAndLeavesOutRegenerableFiles() throws Exception {
        project();
        Backups.Entry e = b.create("plugins/hello", "build").orElseThrow();
        List<String> names = b.names(e.id());
        assertTrue(names.toString(), names.contains("src/main/java/x/build/Tool.java"));
        assertTrue(names.contains("src/main/resources/plugin.yml"));
        assertTrue(names.contains("core/out"));
        assertTrue(names.stream().noneMatch(n -> n.startsWith("build/") || n.startsWith(".gradle/") || n.startsWith("core/build/")));
    }

    @Test public void aServerBackupHoldsWorldsConfigsAndPluginData() throws Exception {
        for (String f : List.of("world/level.dat", "world/region/r.0.0.mca", "world_nether/DIM-1/region/r.0.0.mca", "plugins/Hello/config.yml",
                "plugins/Hello/data.db", "server.properties", "config/paper-global.yml", "paper.jar",
                "cache/mojang_1.jar", "libraries/a.jar", "versions/b.jar", "logs/latest.log", "world/session.lock", "plugins/.paper-remapped/h.jar")) {
            put("test-servers/test1/" + f, f);
        }
        List<String> names = b.names(b.create("test-servers/test1", "start").orElseThrow().id());
        assertTrue(names.containsAll(List.of("world/level.dat", "world/region/r.0.0.mca", "world_nether/DIM-1/region/r.0.0.mca",
                "plugins/Hello/config.yml", "plugins/Hello/data.db", "server.properties", "config/paper-global.yml", "paper.jar")));
        for (String gone : List.of("cache/", "libraries/", "versions/", "logs/", "world/session.lock", "plugins/.paper-remapped/")) {
            assertTrue(gone, names.stream().noneMatch(n -> n.startsWith(gone)));
        }
    }

    @Test public void assetsAreOneBackup() throws Exception {
        put("models/sword.bbmodel", "m");
        put("textures/sword.png", "t");
        put("resourcepacks/vcc/pack.mcmeta", "p");
        List<String> names = b.names(b.create("assets", "build").orElseThrow().id());
        assertTrue(names.containsAll(List.of("models/sword.bbmodel", "textures/sword.png", "resourcepacks/vcc/pack.mcmeta")));
        assertTrue(names.stream().noneMatch(n -> n.startsWith("test-servers/") || n.startsWith("backups/")));
    }

    @Test public void unchangedFilesDontUseUpABackup() throws Exception {
        project();
        assertTrue(b.create("plugins/hello", "build").isPresent());
        put("plugins/hello/build/libs/hello.jar", "a new output");
        assertTrue(b.create("plugins/hello", "build").isEmpty());
        put("plugins/hello/build.gradle", "v2 longer");
        assertTrue(b.create("plugins/hello", "build").isPresent());
        assertEquals(2, b.list().size());
    }

    @Test public void keepsFiveProjectAndThreeServerBackupsPlusPinnedOnes() throws Exception {
        project();
        String first = null;
        for (int i = 0; i < 8; i++) {
            put("plugins/hello/build.gradle", "x".repeat(i + 10));
            String id = b.create("plugins/hello", "build").orElseThrow().id();
            if (i == 0) b.pin(first = id, true);
            put("test-servers/t/world/level.dat", "y".repeat(i + 1));
            b.create("test-servers/t", "start").orElseThrow();
        }
        assertEquals(6, b.list().stream().filter(e -> e.target().equals("plugins/hello")).count());
        assertEquals(3, b.list().stream().filter(e -> e.target().equals("test-servers/t")).count());
        String pinned = first;
        assertTrue(b.list().stream().anyMatch(e -> e.id().equals(pinned) && e.pinned()));
    }

    private void noise(String rel, int bytes, int seed) throws Exception {
        byte[] d = new byte[bytes];
        new Random(seed).nextBytes(d);
        Files.createDirectories(root.resolve(rel).getParent());
        Files.write(root.resolve(rel), d);
    }

    @Test public void theTotalCapRemovesTheOldestButNeverPinnedOrLastBackups() throws Exception {
        Backups small = backups(new Settings(5, 3, 1_000_000, 0));
        noise("plugins/other/src/a.bin", 200_000, 1);
        String other = small.create("plugins/other", "build").orElseThrow().id(); // the only backup of that project
        String pinned = null;
        for (int i = 0; i < 5; i++) {
            noise("plugins/hello/src/a.bin", 300_000 + i, i + 2);
            String id = small.create("plugins/hello", "build").orElseThrow().id();
            if (i == 0) small.pin(pinned = id, true);
        }
        List<String> left = small.list().stream().map(Backups.Entry::id).toList();
        assertTrue(left.contains(pinned) && left.contains(other));
        assertTrue(small.totalBytes() <= 1_000_000);
        noise("plugins/hello/src/a.bin", 900_000, 99);
        WorkbenchException e = assertThrows(WorkbenchException.class, () -> small.create("plugins/hello", "build"));
        assertTrue(e.getMessage(), e.getMessage().contains("cap"));
        assertTrue(small.list().stream().map(Backups.Entry::id).toList().containsAll(List.of(pinned, other)));
    }

    @Test public void restoreBringsBackOldFilesAndRemovesNewOnesAndKeepsCaches() throws Exception {
        project();
        String id = b.create("plugins/hello", "build").orElseThrow().id();
        put("plugins/hello/build.gradle", "broken");
        put("plugins/hello/src/main/java/x/Added.java", "added later");
        Files.delete(root.resolve("plugins/hello/src/main/resources/plugin.yml"));
        String safety = b.restore(id).orElseThrow().id();
        assertEquals("v1", get("plugins/hello/build.gradle"));
        assertEquals("name: hello", get("plugins/hello/src/main/resources/plugin.yml"));
        assertNull(get("plugins/hello/src/main/java/x/Added.java"));
        assertEquals("cache", get("plugins/hello/.gradle/cache.bin"));
        b.restore(safety); // and the restore itself can be undone
        assertEquals("broken", get("plugins/hello/build.gradle"));
        assertEquals("added later", get("plugins/hello/src/main/java/x/Added.java"));
    }

    @Test public void aDeletedProjectAndAssetsComeBack() throws Exception {
        project();
        put("models/a.bbmodel", "1");
        String id = b.create("plugins/hello", "build").orElseThrow().id();
        String assets = b.create("assets", "build").orElseThrow().id();
        dev.valeria.vcc.workbench.sandbox.Links.deleteTree(root.resolve("plugins/hello"));
        put("models/a.bbmodel", "ruined");
        b.restore(id);
        b.restore(assets);
        assertEquals("v1", get("plugins/hello/build.gradle"));
        assertEquals("1", get("models/a.bbmodel"));
        assertTrue(Files.isDirectory(root.resolve("backups")));
    }

    @Test public void aRestoreInterruptedAtAnyStepIsUndoneAtTheNextStart() throws Exception {
        for (int stopAt = 0; stopAt < 12; stopAt++) {
            dev.valeria.vcc.workbench.sandbox.Links.deleteTree(root.resolve("plugins/hello"));
            project();
            Backups c = backups(Settings.DEFAULTS);
            put("plugins/hello/only-old.txt", "old " + stopAt);
            String id = c.create("plugins/hello", "build").orElseThrow().id();
            Files.delete(root.resolve("plugins/hello/only-old.txt"));
            put("plugins/hello/build.gradle", "current " + stopAt);
            int[] left = {stopAt};
            c.beforeMove = () -> { if (left[0]-- == 0) throw new CrashNow(); };
            boolean crashed = false;
            try {
                c.restore(id);
            } catch (CrashNow e) {
                crashed = true;
            }
            backups(Settings.DEFAULTS).recover();
            assertEquals("step " + stopAt, crashed ? "current " + stopAt : "v1", get("plugins/hello/build.gradle"));
            assertEquals("step " + stopAt, crashed ? null : "old " + stopAt, get("plugins/hello/only-old.txt"));
            assertEquals("name: hello", get("plugins/hello/src/main/resources/plugin.yml"));
            if (stopAt == 0) assertTrue(crashed);
        }
    }

    private static final class CrashNow extends Error {}

    @Test public void aDamagedBackupIsRefusedAndNothingChanges() throws Exception {
        project();
        noise("plugins/hello/src/a.bin", 50_000, 3);
        Backups.Entry e = b.create("plugins/hello", "build").orElseThrow();
        Path zip = b.file(e.id());
        byte[] d = Files.readAllBytes(zip);
        for (int i = d.length / 2; i < d.length / 2 + 200; i++) d[i] ^= 0x55;
        Files.write(zip, d);
        put("plugins/hello/build.gradle", "current");
        assertThrows(WorkbenchException.class, () -> b.restore(e.id()));
        assertEquals("current", get("plugins/hello/build.gradle"));
    }

    @Test public void aBackupCantWriteOutsideItsTarget() throws Exception {
        project();
        Backups.Entry e = b.create("plugins/hello", "build").orElseThrow();
        try (var z = new java.util.zip.ZipOutputStream(Files.newOutputStream(b.file(e.id())))) {
            z.putNextEntry(new java.util.zip.ZipEntry("../../escaped.txt"));
            z.write(1);
            z.closeEntry();
        }
        assertThrows(WorkbenchException.class, () -> b.restore(e.id()));
        assertFalse(Files.exists(root.resolve("escaped.txt")));
        assertEquals("v1", get("plugins/hello/build.gradle"));
    }

    @Test public void linksAreNeverFollowedIntoABackup() throws Exception {
        project();
        Path secret = Files.writeString(Files.createDirectories(root.resolve("elsewhere")).resolve("secret.txt"), "personal");
        Files.createSymbolicLink(root.resolve("plugins/hello/linkdir"), secret.getParent());
        Files.createSymbolicLink(root.resolve("plugins/hello/link.txt"), secret);
        Backups.Entry e = b.create("plugins/hello", "build").orElseThrow();
        assertTrue(b.names(e.id()).stream().noneMatch(n -> n.startsWith("link")));
        assertEquals(2, e.skippedLinks());
    }

    @Test public void badTargetsAndIdsAreRefused() throws Exception {
        for (String t : List.of("..", "plugins/..", "plugins/a/b", "logs", "backups/x", "", "test-servers/../plugins")) {
            assertThrows(t, WorkbenchException.class, () -> b.create(t, "manual"));
        }
        for (String id : List.of("../x", "plugins/hello/../../x", "plugins/hello/none")) {
            assertThrows(id, WorkbenchException.class, () -> b.restore(id));
        }
    }

    @Test public void noBackupWhenItWouldEatTheFreeSpaceFloor() throws Exception {
        project();
        Backups full = new Backups(root, Settings.DEFAULTS, Clock.systemUTC(), () -> Settings.DEFAULTS.minFreeBytes());
        WorkbenchException e = assertThrows(WorkbenchException.class, () -> full.create("plugins/hello", "build"));
        assertTrue(e.getMessage(), e.getMessage().contains("free"));
    }

    @Test public void settingsHaveTheAgreedDefaultsAndCanBeChanged() throws Exception {
        Settings d = Settings.load(root);
        assertEquals(5, d.projectBackups());
        assertEquals(3, d.serverBackups());
        assertEquals(20L << 30, d.capBytes());
        assertEquals(10L << 30, d.minFreeBytes());
        assertTrue(Files.exists(root.resolve(Settings.FILE)));
        Files.writeString(root.resolve(Settings.FILE), "backup.projects=9\nbackup.servers=nonsense\nbackup.cap.gb=40\ndisk.floor.gb=15\n");
        Settings s = Settings.load(root);
        assertEquals(9, s.projectBackups());
        assertEquals(3, s.serverBackups());
        assertEquals(40L << 30, s.capBytes());
        assertEquals(15L << 30, s.minFreeBytes());
    }
}
