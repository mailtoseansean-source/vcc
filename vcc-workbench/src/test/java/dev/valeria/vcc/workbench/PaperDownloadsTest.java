package dev.valeria.vcc.workbench;

import org.junit.Test;

import java.net.URI;

import static org.junit.Assert.*;

public class PaperDownloadsTest {
    private static final String BUILDS = """
            [
              {"id": 41, "channel": "STABLE", "downloads": {"server:default": {"name": "paper-1.21.11-41.jar",
                "url": "https://fill-data.papermc.io/v1/objects/aa/paper-1.21.11-41.jar",
                "checksums": {"sha256": "%s"}, "size": 55000000}}},
              {"id": 42, "channel": "BETA", "downloads": {"server:default": {"name": "paper-1.21.11-42.jar",
                "url": "https://fill-data.papermc.io/v1/objects/bb/paper-1.21.11-42.jar",
                "checksums": {"sha256": "bb"}, "size": 1}}},
              {"id": 40, "channel": "STABLE", "downloads": {"server:default": {"name": "paper-1.21.11-40.jar",
                "url": "https://fill-data.papermc.io/v1/objects/cc/paper-1.21.11-40.jar",
                "checksums": {"sha256": "cc"}, "size": 1}}}
            ]""".formatted("a".repeat(64));

    @Test public void picksTheNewestStableBuild() throws Exception {
        PaperDownloads.Build b = PaperDownloads.latestStable("1.21.11", BUILDS);
        assertEquals(41, b.number());
        assertEquals("paper-1.21.11-41.jar", b.fileName());
        assertEquals("a".repeat(64), b.sha256());
        assertEquals(55000000L, b.size());
    }

    @Test public void buildsListUrlIsPaperMcsOwn() {
        assertEquals(URI.create("https://fill.papermc.io/v3/projects/paper/versions/1.21.11/builds"), PaperDownloads.buildsUrl("1.21.11"));
    }

    @Test(expected = WorkbenchException.class) public void refusesDownloadsFromOtherHosts() throws Exception {
        PaperDownloads.latestStable("1.21.11", BUILDS.replace("fill-data.papermc.io", "evil.example.com"));
    }

    @Test(expected = WorkbenchException.class) public void refusesBadFileNames() throws Exception {
        PaperDownloads.latestStable("1.21.11", BUILDS.replace("paper-1.21.11-41.jar\",", "..\\\\\\\\x.jar\","));
    }

    @Test(expected = WorkbenchException.class) public void refusesMissingChecksum() throws Exception {
        PaperDownloads.latestStable("1.21.11", BUILDS.replace("a".repeat(64), "short"));
    }

    @Test(expected = WorkbenchException.class) public void refusesBadVersionText() throws Exception {
        PaperDownloads.checkVersion("1.21.11/../x");
    }

    @Test(expected = WorkbenchException.class) public void noStableBuildIsAPlainRefusal() throws Exception {
        PaperDownloads.latestStable("1.21.11", "[]");
    }
}
