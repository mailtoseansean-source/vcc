package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class WinCommandLineTest {
    @Test public void plainArgumentsStayPlain() throws Exception {
        assertEquals("C:\\jdk\\bin\\java.exe -Xmx2048M -jar paper.jar --nogui",
                WinCommandLine.build(List.of("C:\\jdk\\bin\\java.exe", "-Xmx2048M", "-jar", "paper.jar", "--nogui"), "C:\\Windows"));
    }

    @Test public void spacesAndQuotesFollowTheMicrosoftRules() throws Exception {
        assertEquals("\"C:\\Program Files\\x\\java.exe\" \"a b\" \"say \\\"hi\\\"\" \"c:\\dir with space\\\\\"",
                WinCommandLine.build(List.of("C:\\Program Files\\x\\java.exe", "a b", "say \"hi\"", "c:\\dir with space\\"), "C:\\Windows"));
        assertEquals("C:\\x.exe \"\"", WinCommandLine.build(List.of("C:\\x.exe", ""), "C:\\Windows"));
    }

    @Test public void batchFilesRunThroughCmdWithTheirFullPath() throws Exception {
        assertEquals("C:\\Windows\\System32\\cmd.exe /d /s /c \"\"C:\\VCC\\mods\\a b\\gradlew.bat\" build --no-daemon\"",
                WinCommandLine.build(List.of("C:\\VCC\\mods\\a b\\gradlew.bat", "build", "--no-daemon"), "C:\\Windows"));
    }

    @Test public void batchArgumentsWithCmdCharactersAreRefused() {
        for (String bad : List.of("a&b", "a|b", "a\"b", "%PATH%", "a^b", "a<b", "a>b", "a\nb", "a!b")) {
            try {
                WinCommandLine.build(List.of("C:\\x\\gradlew.bat", bad), "C:\\Windows");
                fail("accepted " + bad);
            } catch (WorkbenchException expected) {
                // refused
            }
        }
    }

    @Test(expected = WorkbenchException.class) public void programMustBeAnAbsolutePath() throws Exception {
        WinCommandLine.build(List.of("java.exe", "-version"), "C:\\Windows");
    }

    @Test(expected = WorkbenchException.class) public void nulCharactersAreRefused() throws Exception {
        WinCommandLine.build(List.of("C:\\x\\java.exe", "a\0b"), "C:\\Windows");
    }
}
