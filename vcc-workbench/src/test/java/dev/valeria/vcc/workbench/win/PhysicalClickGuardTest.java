package dev.valeria.vcc.workbench.win;

import org.junit.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** A click made with SendInput (what automation and computer-use tools do) must never count as physical. */
public class PhysicalClickGuardTest {
    @Test public void injectedClicksAreRecognised() throws Throwable {
        assumeTrue("Windows only", System.getProperty("os.name").toLowerCase().startsWith("windows"));
        assertTrue("hook installed", PhysicalClickGuard.install());
        Linker l = Linker.nativeLinker();
        var sendInput = l.downcallHandle(SymbolLookup.libraryLookup("user32", Arena.global()).find("SendInput").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
        try (Arena a = Arena.ofConfined()) {
            // INPUT (40 bytes on x64): type@0 = INPUT_MOUSE, MOUSEINPUT at 8: dx, dy, mouseData, dwFlags@20, time, extra
            MemorySegment in = a.allocate(80, 8);
            in.set(JAVA_INT, 0, 0);
            in.set(JAVA_INT, 20, 0x0002); // MOUSEEVENTF_LEFTDOWN
            in.set(JAVA_INT, 40, 0);
            in.set(JAVA_INT, 60, 0x0004); // MOUSEEVENTF_LEFTUP
            int sent = (int) sendInput.invoke(2, in, 40);
            Thread.sleep(500);
            System.out.println("CLICK GUARD: SendInput sent " + sent + ", hook saw: " + PhysicalClickGuard.lastSeen());
            assertFalse("an injected click must not count", PhysicalClickGuard.lastClickWasPhysical());
            if (sent == 2) assertEquals("injected", PhysicalClickGuard.lastSeen());
        }
    }
}
