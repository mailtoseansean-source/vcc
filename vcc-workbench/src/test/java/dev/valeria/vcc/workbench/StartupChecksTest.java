package dev.valeria.vcc.workbench;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class StartupChecksTest {
    private static final String MEDIUM = """
            GROUP INFORMATION
            Group Name                             Type             SID          Attributes
            Everyone                               Well-known group S-1-1-0      Mandatory group
            BUILTIN\\Users                          Alias            S-1-5-32-545 Mandatory group
            Mandatory Label\\Medium Mandatory Level Label            S-1-16-8192
            """;
    private static final String HIGH = MEDIUM.replace("Medium Mandatory Level Label            S-1-16-8192",
            "High Mandatory Level Label              S-1-16-12288");

    @Test public void mediumIntegrityIsNotElevated() {
        assertFalse(StartupChecks.isElevated(MEDIUM));
    }

    @Test public void highIntegrityIsElevated() {
        assertTrue(StartupChecks.isElevated(HIGH));
        assertTrue(StartupChecks.isElevated("Mandatory Label\\System Mandatory Level Label S-1-16-16384"));
    }

    @Test public void integrityMustBeProvenMediumOrLow() {
        assertTrue(StartupChecks.integrityOk(0, MEDIUM));
        assertFalse(StartupChecks.integrityOk(0, HIGH));
        assertFalse("garbage output fails closed", StartupChecks.integrityOk(0, "ERROR: something broke"));
        assertFalse("non-zero exit fails closed", StartupChecks.integrityOk(1, MEDIUM));
    }

    @Test public void rootFolderMustBeAPlainWorkspace() throws Exception {
        java.nio.file.Path home = java.nio.file.Path.of(System.getProperty("user.home"));
        assertTrue(StartupChecks.rootProblem(java.nio.file.Path.of("/")).isPresent());
        assertTrue(StartupChecks.rootProblem(home).isPresent());
        assertTrue(StartupChecks.rootProblem(java.nio.file.Path.of("/definitely/missing/vcc")).isPresent());
        java.nio.file.Path ok = java.nio.file.Files.createTempDirectory("vcc-root");
        assertTrue(StartupChecks.rootProblem(ok).isEmpty());
    }

    @Test public void claudeAncestorFoundByExecutableName() {
        assertTrue(StartupChecks.hasClaudeAncestor(List.of("C:\\Program Files\\nodejs\\node.exe",
                "C:\\Users\\mailt\\AppData\\Local\\AnthropicClaude\\app-1.0\\Claude.exe")));
        assertFalse(StartupChecks.hasClaudeAncestor(List.of("C:\\Windows\\System32\\cmd.exe",
                "C:\\Windows\\explorer.exe")));
    }

    @Test public void refusalMatrix() {
        assertTrue(StartupChecks.refuseReason(true, true, false).orElseThrow().contains("administrator"));
        assertTrue(StartupChecks.refuseReason(true, false, true).orElseThrow().contains("administrator"));
        assertTrue(StartupChecks.refuseReason(false, false, false).orElseThrow().contains("Claude app"));
        assertTrue(StartupChecks.refuseReason(false, false, true).isEmpty());
        assertTrue(StartupChecks.refuseReason(false, true, false).isEmpty());
    }
}
