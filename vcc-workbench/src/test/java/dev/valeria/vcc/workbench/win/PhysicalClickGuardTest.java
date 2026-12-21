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
            if (sent == 2) assertEquals("injected", PhysicalClickGuard.lastSeen());
            assertFalse("an injected click must not count", PhysicalClickGuard.lastClickWasPhysical());
            assertFalse("an injected click must not count for a button either",
                    PhysicalClickGuard.consumeRealClickInside("no such window", new java.awt.Rectangle(0, 0, 100000, 100000), 1.0));
        }
    }

    /** A click posted straight to the window (PostMessage) reaches Swing but never the hook, so it must not count. */
    @Test public void postedClickOnTheButtonDoesNotCount() throws Throwable {
        assumeTrue("Windows only", System.getProperty("os.name").toLowerCase().startsWith("windows"));
        assumeTrue("needs a desktop", !java.awt.GraphicsEnvironment.isHeadless());
        assertTrue(PhysicalClickGuard.install());
        String title = "vcc click test " + System.nanoTime();
        java.util.concurrent.atomic.AtomicInteger released = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean counted = new java.util.concurrent.atomic.AtomicBoolean();
        javax.swing.JFrame[] f = new javax.swing.JFrame[1];
        javax.swing.JButton[] btn = new javax.swing.JButton[1];
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            f[0] = new javax.swing.JFrame(title);
            btn[0] = new javax.swing.JButton("Allow");
            btn[0].addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseReleased(java.awt.event.MouseEvent e) {
                    released.incrementAndGet();
                    java.awt.Rectangle r = javax.swing.SwingUtilities.convertRectangle(btn[0].getParent(), btn[0].getBounds(), f[0].getRootPane());
                    if (PhysicalClickGuard.consumeRealClickInside(title, r, f[0].getGraphicsConfiguration().getDefaultTransform().getScaleX())) counted.set(true);
                }
            });
            f[0].getContentPane().add(btn[0]);
            f[0].setSize(300, 200);
            f[0].setVisible(true);
        });
        Thread.sleep(1000);
        Linker l = Linker.nativeLinker();
        SymbolLookup u32 = SymbolLookup.libraryLookup("user32", Arena.global());
        var find = l.downcallHandle(u32.find("FindWindowW").orElseThrow(), FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
        var post = l.downcallHandle(u32.find("PostMessageW").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, java.lang.foreign.ValueLayout.JAVA_LONG, java.lang.foreign.ValueLayout.JAVA_LONG));
        try (Arena a = Arena.ofConfined()) {
            byte[] tb = (title + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
            MemorySegment t = a.allocate(tb.length, 2);
            MemorySegment.copy(tb, 0, t, java.lang.foreign.ValueLayout.JAVA_BYTE, 0, tb.length);
            MemorySegment hwnd = (MemorySegment) find.invoke(MemorySegment.NULL, t);
            assertTrue("window found", hwnd.address() != 0);
            double scale = f[0].getGraphicsConfiguration().getDefaultTransform().getScaleX();
            java.awt.Rectangle r = javax.swing.SwingUtilities.convertRectangle(btn[0].getParent(), btn[0].getBounds(), f[0].getRootPane());
            long x = (long) ((r.x + r.width / 2) * scale), y = (long) ((r.y + r.height / 2) * scale);
            long lp = (y << 16) | (x & 0xffff);
            int down = (int) post.invoke(hwnd, 0x0201, 1L, lp);
            int up = (int) post.invoke(hwnd, 0x0202, 0L, lp);
            Thread.sleep(1500);
            System.out.println("CLICK GUARD posted: down=" + down + " up=" + up + " swing saw releases=" + released.get() + " counted=" + counted.get());
            assertFalse("a posted click must never count", counted.get());
            // Position check: click for real screen coordinates (injected, so never allowed) on and off the button.
            var cts = l.downcallHandle(u32.find("ClientToScreen").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
            var setPos = l.downcallHandle(u32.find("SetCursorPos").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT));
            var send = l.downcallHandle(u32.find("SendInput").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
            javax.swing.SwingUtilities.invokeAndWait(() -> { f[0].setAlwaysOnTop(true); f[0].toFront(); });
            MemorySegment pt = a.allocate(8, 4);
            assertTrue((int) cts.invoke(hwnd, pt) != 0);
            MemorySegment in = a.allocate(80, 8);
            in.set(JAVA_INT, 20, 0x0002);
            in.set(JAVA_INT, 60, 0x0004);
            int moved = (int) setPos.invoke(pt.get(JAVA_INT, 0) + (int) x, pt.get(JAVA_INT, 4) + (int) y);
            int sent = (int) send.invoke(2, in, 40);
            Thread.sleep(700);
            boolean on = PhysicalClickGuard.lastClickLandedOn(title, r, scale);
            boolean elsewhere = PhysicalClickGuard.lastClickLandedOn(title, new java.awt.Rectangle(r.x, r.y, 5, 5), scale);
            System.out.println("CLICK GUARD position: moved=" + moved + " sent=" + sent + " scale=" + scale + " on=" + on + " elsewhere=" + elsewhere);
            assumeTrue("the runner accepted the click", moved != 0 && sent == 2);
            assertTrue("a click on the button is located on the button", on);
            assertFalse("a click outside the rectangle is not", elsewhere);
            assertFalse("and it still isn't allowed, because software made it", PhysicalClickGuard.consumeRealClickInside(title, r, scale));
        } finally {
            javax.swing.SwingUtilities.invokeAndWait(() -> f[0].dispose());
        }
    }
}
