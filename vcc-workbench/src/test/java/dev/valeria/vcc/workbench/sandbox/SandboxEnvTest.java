package dev.valeria.vcc.workbench.sandbox;

import org.junit.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.Assert.*;

public class SandboxEnvTest {
    private static final Map<String, String> PARENT = Map.of(
            "SystemRoot", "C:\\Windows", "PATH", "C:\\Users\\mailt\\bin;C:\\Windows\\System32", "USERNAME", "mailt",
            "GH_TOKEN", "ghp_secret", "APPDATA", "C:\\Users\\mailt\\AppData\\Roaming", "NUMBER_OF_PROCESSORS", "16",
            "PROCESSOR_ARCHITECTURE", "AMD64", "ComSpec", "C:\\Windows\\System32\\cmd.exe", "PATHEXT", ".COM;.EXE;.BAT");

    @Test public void onlyAllowlistedSystemValuesAndTheJobsOwnAreKept() {
        Map<String, String> env = SandboxEnv.build(PARENT, Path.of("/vcc/sandboxes/b/home"), Path.of("/vcc/sandboxes/b/tmp"),
                Map.of("JAVA_HOME", "C:\\jdk21"));
        assertFalse(env.containsKey("GH_TOKEN"));
        assertFalse(env.containsKey("USERNAME"));
        assertEquals("C:\\Windows", env.get("SystemRoot"));
        assertEquals("16", env.get("NUMBER_OF_PROCESSORS"));
        assertEquals("C:\\jdk21", env.get("JAVA_HOME"));
        assertEquals("C:\\Windows\\System32;C:\\Windows;C:\\Windows\\System32\\Wbem", env.get("PATH"));
        String home = Path.of("/vcc/sandboxes/b/home").toString();
        String tmp = Path.of("/vcc/sandboxes/b/tmp").toString();
        for (String k : new String[]{"USERPROFILE", "HOME", "APPDATA", "LOCALAPPDATA"}) assertTrue(k, env.get(k).startsWith(home));
        assertEquals(tmp, env.get("TEMP"));
        assertEquals(tmp, env.get("TMP"));
    }

    @Test public void theJobCannotOverrideTheSandboxFolders() {
        Map<String, String> env = SandboxEnv.build(PARENT, Path.of("/h"), Path.of("/t"), Map.of("TEMP", "C:\\Users\\mailt", "USERPROFILE", "C:\\Users\\mailt"));
        assertEquals(Path.of("/t").toString(), env.get("TEMP"));
        assertEquals(Path.of("/h").toString(), env.get("USERPROFILE"));
    }

    @Test public void blockIsSortedCaseInsensitivelyAndDoubleNulTerminated() {
        String block = SandboxEnv.block(Map.of("b", "2", "A", "1", "c", "3"));
        assertEquals("A=1\0b=2\0c=3\0\0", block);
    }

    @Test(expected = IllegalArgumentException.class) public void namesWithEqualsOrNulAreRefused() {
        SandboxEnv.block(Map.of("A=B", "1"));
    }
}
