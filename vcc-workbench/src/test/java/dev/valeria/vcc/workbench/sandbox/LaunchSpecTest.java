package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;
import org.junit.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class LaunchSpecTest {
    private static LaunchSpec spec(String name, Limits l) {
        return new LaunchSpec(List.of("/bin/true"), Path.of("/tmp"), Map.of(), l, name, List.of(Path.of("/tmp")), List.of(), false);
    }

    @Test public void sandboxNamesAreShortAndSafe() throws Exception {
        spec("vcc.build.hello", Limits.BUILD).check();
        spec("vcc.server.test1", Limits.server(2048)).check();
        for (String bad : List.of("", "vcc build", "vcc/../x", "x".repeat(65), "vcc.build.a\\b", "Vcc;rm")) {
            try {
                spec(bad, Limits.BUILD).check();
                fail("accepted " + bad);
            } catch (WorkbenchException expected) {
                // refused
            }
        }
    }

    @Test public void limitsAreBounded() {
        assertEquals(2048 + 1536, Limits.server(2048).memoryMb());
        assertTrue(Limits.BUILD.memoryMb() >= 4096);
        try {
            new Limits(10, 50, 8).check();
            fail();
        } catch (WorkbenchException expected) {
            // too little memory
        }
        try {
            new Limits(2048, 0, 8).check();
            fail();
        } catch (WorkbenchException expected) {
            // cpu 0
        }
        try {
            new Limits(2048, 101, 8).check();
            fail();
        } catch (WorkbenchException expected) {
            // cpu > 100
        }
    }

    @Test(expected = WorkbenchException.class) public void aSandboxNeedsAtLeastOneWritableFolder() throws Exception {
        new LaunchSpec(List.of("/bin/true"), Path.of("/tmp"), Map.of(), Limits.BUILD, "vcc.build.x", List.of(), List.of(), false).check();
    }
}
