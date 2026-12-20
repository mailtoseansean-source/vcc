package dev.valeria.vcc.workbench;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class WindowApprovalsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** Stands in for the window program: a shell script that answers with an exit code. */
    private WindowApprovals approvals(String script, Duration timeout, List<List<String>> launched) throws Exception {
        Path fake = Files.createTempFile(tmp.getRoot().toPath(), "fake-window", ".sh");
        Files.writeString(fake, "#!/bin/sh\n" + script + "\n");
        fake.toFile().setExecutable(true);
        return new WindowApprovals(tmp.getRoot().toPath().resolve("asks"), timeout,
                questionFile -> { List<String> cmd = List.of("sh", fake.toString(), questionFile.toString()); launched.add(cmd); return cmd; });
    }

    @Test public void onlyTheAllowCodeMeansAllow() throws Exception {
        List<List<String>> launched = new ArrayList<>();
        assertTrue(approvals("exit " + ApprovalWindow.ALLOW_EXIT_CODE, Duration.ofSeconds(10), launched).ask("Allow this build?", "body"));
        assertEquals(1, launched.size());
    }

    @Test public void exitZeroIsNotAllowBecauseACrashedWindowExitsZero() throws Exception {
        assertFalse(approvals("exit 0", Duration.ofSeconds(10), new ArrayList<>()).ask("t", "b"));
    }

    @Test public void anyOtherExitMeansDeny() throws Exception {
        assertFalse(approvals("exit 1", Duration.ofSeconds(10), new ArrayList<>()).ask("t", "b"));
        assertFalse(approvals("exit 7", Duration.ofSeconds(10), new ArrayList<>()).ask("t", "b"));
    }

    @Test(timeout = 15000) public void noAnswerInTimeMeansDenyAndClosesTheWindow() throws Exception {
        Path marker = tmp.getRoot().toPath().resolve("still-running");
        WindowApprovals a = approvals("sleep 30; touch " + marker, Duration.ofSeconds(2), new ArrayList<>());
        assertFalse(a.ask("t", "b"));
        Thread.sleep(500);
        assertFalse(Files.exists(marker));
    }

    @Test public void theWindowGetsTheTitleAndBodyThroughAFileAndTheFileIsRemoved() throws Exception {
        Path copy = tmp.getRoot().toPath().resolve("seen.txt");
        assertTrue(approvals("cp \"$1\" " + copy + "; exit " + ApprovalWindow.ALLOW_EXIT_CODE, Duration.ofSeconds(10), new ArrayList<>()).ask("Allow this build?", "Line one\nLine two"));
        String seen = Files.readString(copy);
        assertTrue(seen, seen.startsWith("Allow this build?\n"));
        assertTrue(seen, seen.contains("Line two"));
        try (var s = Files.list(tmp.getRoot().toPath().resolve("asks"))) {
            assertEquals("question files are cleaned up", 0, s.count());
        }
    }

    @Test(timeout = 30000) public void theRealWindowProgramWithoutAScreenIsDeny() throws Exception {
        // The real ApprovalWindow, launched the real way, in a headless JVM: it must not come back as Allow.
        String cp = System.getProperty("java.class.path");
        WindowApprovals a = new WindowApprovals(tmp.getRoot().toPath().resolve("asks3"), Duration.ofSeconds(20),
                q -> List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Djava.awt.headless=true",
                        "-cp", cp, ApprovalWindow.class.getName(), q.toString()));
        assertFalse(a.ask("t", "b"));
    }

    @Test public void missingWindowProgramMeansDeny() throws Exception {
        WindowApprovals a = new WindowApprovals(tmp.newFolder("asks2").toPath(), Duration.ofSeconds(5),
                q -> List.of("/definitely/not/a/program", q.toString()));
        assertFalse(a.ask("t", "b"));
    }
}
