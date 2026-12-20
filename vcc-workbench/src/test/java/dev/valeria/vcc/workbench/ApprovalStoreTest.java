package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.Assert.*;

public class ApprovalStoreTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void remembersApprovalsAcrossRestarts() throws Exception {
        Path f = tmp.getRoot().toPath().resolve("approvals.json");
        ApprovalStore a = new ApprovalStore(f);
        assertFalse(a.isApproved("build:mods/x", "h1"));
        a.approve("build:mods/x", "h1", Map.of("build.gradle", "aa"));
        ApprovalStore b = new ApprovalStore(f);
        assertTrue(b.isApproved("build:mods/x", "h1"));
        assertFalse(b.isApproved("build:mods/x", "h2"));
        assertEquals(Map.of("build.gradle", "aa"), b.files("build:mods/x"));
    }
}
