package dev.valeria.vcc.workbench.win;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Tells a real mouse click from one made by software. A low-level mouse hook sees every button press with
 * Windows' own flag for injected input (SendInput, automation, Claude's computer-use tools). The Allow button
 * only counts a press and release that Windows did not mark as injected.
 */
public final class PhysicalClickGuard {
    private static final int WH_MOUSE_LL = 14, WM_LBUTTONDOWN = 0x0201, WM_LBUTTONUP = 0x0202;
    private static final int LLMHF_INJECTED = 0x1, LLMHF_LOWER_IL_INJECTED = 0x2;
    private static final Linker L = Linker.nativeLinker();
    private static final SymbolLookup USER32 = SymbolLookup.libraryLookup("user32", Arena.global());
    private static final SymbolLookup KERNEL32 = SymbolLookup.libraryLookup("kernel32", Arena.global());

    private static volatile long downAt, upAt;
    /** Where a press or release happened, taken inside the hook: the top window there and its client origin, at that moment. */
    private record Spot(int x, int y, long window, int originX, int originY) {}

    private static volatile Spot downSpot, upSpot;
    private static volatile boolean downInjected = true, upInjected = true;
    private static volatile boolean installed;

    private PhysicalClickGuard() {}

    private static MethodHandle u(String n, FunctionDescriptor fd) {
        return L.downcallHandle(USER32.find(n).orElseThrow(), fd);
    }

    // Looked up once: the hook runs on every mouse event, and a slow hook gets removed by Windows.
    private static final MethodHandle CALL_NEXT = u("CallNextHookEx", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS));
    private static final java.lang.foreign.StructLayout POINT = java.lang.foreign.MemoryLayout.structLayout(JAVA_INT.withName("x"), JAVA_INT.withName("y"));
    private static final MethodHandle GET_WINDOW_PID = u("GetWindowThreadProcessId", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle GET_WINDOW_TEXT = u("GetWindowTextW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle WINDOW_FROM_POINT = u("WindowFromPoint", FunctionDescriptor.of(ADDRESS, POINT));
    private static final MethodHandle GET_ANCESTOR = u("GetAncestor", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle CLIENT_TO_SCREEN = u("ClientToScreen", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final int GA_ROOT = 2;

    /** Installs the hook on its own thread (low-level hooks need a message loop). True when it is running. */
    public static boolean install() {
        CountDownLatch ready = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try {
                MethodHandle cb = MethodHandles.lookup().findStatic(PhysicalClickGuard.class, "hook",
                        MethodType.methodType(long.class, int.class, long.class, MemorySegment.class));
                MemorySegment stub = L.upcallStub(cb, FunctionDescriptor.of(JAVA_LONG, JAVA_INT, JAVA_LONG, ADDRESS), Arena.global());
                MemorySegment module = (MemorySegment) L.downcallHandle(KERNEL32.find("GetModuleHandleW").orElseThrow(),
                        FunctionDescriptor.of(ADDRESS, ADDRESS)).invoke(MemorySegment.NULL);
                MemorySegment h = (MemorySegment) u("SetWindowsHookExW", FunctionDescriptor.of(ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT))
                        .invoke(WH_MOUSE_LL, stub, module, 0);
                installed = h.address() != 0;
                ready.countDown();
                if (!installed) return;
                MethodHandle getMessage = u("GetMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT));
                try (Arena a = Arena.ofConfined()) {
                    MemorySegment msg = a.allocate(48, 8);
                    while ((int) getMessage.invoke(msg, MemorySegment.NULL, 0, 0) > 0) {
                        // the hook runs inside GetMessage; nothing else to dispatch
                    }
                }
            } catch (Throwable e) {
                installed = false;
                ready.countDown();
            }
        }, "vcc-click-guard");
        t.setDaemon(true);
        t.start();
        try {
            ready.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return installed;
    }

    /** LowLevelMouseProc. MSLLHOOKSTRUCT: pt(8) mouseData(4) flags(4) time(4) extra(8). */
    private static long hook(int code, long wParam, MemorySegment lParam) {
        if (code >= 0 && (wParam == WM_LBUTTONDOWN || wParam == WM_LBUTTONUP)) {
            MemorySegment s = lParam.reinterpret(32);
            int flags = s.get(JAVA_INT, 12);
            boolean injected = (flags & (LLMHF_INJECTED | LLMHF_LOWER_IL_INJECTED)) != 0;
            Spot spot = spot(s.get(JAVA_INT, 0), s.get(JAVA_INT, 4));
            if (wParam == WM_LBUTTONDOWN) {
                downSpot = spot;
                downInjected = injected;
                downAt = System.nanoTime();
            } else {
                upSpot = spot;
                upInjected = injected;
                upAt = System.nanoTime();
            }
        }
        try {
            return (long) CALL_NEXT.invoke(MemorySegment.NULL, code, wParam, lParam);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** For tests: whether the hook has seen any left press yet, and whether that press was flagged injected. */
    static String lastSeen() {
        return downAt == 0 ? "none" : (downInjected ? "injected" : "physical");
    }

    /** Physical screen pixels in, the top-level window at that point out. Null if Windows can't say. */
    private static Spot spot(int x, int y) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment p = a.allocate(POINT);
            p.set(JAVA_INT, 0, x);
            p.set(JAVA_INT, 4, y);
            MemorySegment under = (MemorySegment) WINDOW_FROM_POINT.invoke(p);
            if (under.address() == 0) return null;
            MemorySegment root = (MemorySegment) GET_ANCESTOR.invoke(under, GA_ROOT);
            MemorySegment origin = a.allocate(POINT);
            if (root.address() == 0 || (int) CLIENT_TO_SCREEN.invoke(root, origin) == 0) return null;
            return new Spot(x, y, root.address(), origin.get(JAVA_INT, 0), origin.get(JAVA_INT, 4));
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The check the Allow button uses. True only when the hook saw a real (not injected) press AND release, in the
     * last 2 seconds, both inside the button of this process's own window titled {@code windowTitle}, judged by which
     * window was on top and where it was at the moment of the click. {@code button} is in client-area coordinates in
     * Java units; scale converts them to screen pixels. Posted window messages never reach the hook, so they can't
     * satisfy this. Each real click is used at most once.
     */
    public static boolean consumeRealClickInside(String windowTitle, java.awt.Rectangle button, double scale) {
        long now = System.nanoTime();
        long d = downAt, u = upAt;
        boolean ok = installed && !downInjected && !upInjected && d != 0 && u >= d && now - d < 2_000_000_000L && now - u < 2_000_000_000L;
        Spot ds = downSpot, us = upSpot;
        downAt = 0;
        upAt = 0;
        return ok && landedOn(windowTitle, ds, us, button, scale);
    }

    /** For tests: position check only, for the last click seen (it says nothing about who made the click). */
    static boolean lastClickLandedOn(String windowTitle, java.awt.Rectangle button, double scale) {
        return landedOn(windowTitle, downSpot, upSpot, button, scale);
    }

    private static boolean landedOn(String windowTitle, Spot d, Spot u, java.awt.Rectangle button, double scale) {
        if (d == null || u == null || d.window != u.window) return false;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment hwnd = MemorySegment.ofAddress(d.window);
            MemorySegment pid = a.allocate(JAVA_INT);
            int ignored = (int) GET_WINDOW_PID.invoke(hwnd, pid);
            if (pid.get(JAVA_INT, 0) != (int) ProcessHandle.current().pid()) return false; // someone else's window, whatever its title
            MemorySegment buf = a.allocate(2L * 1024, 2);
            int n = (int) GET_WINDOW_TEXT.invoke(hwnd, buf, 1024);
            String title = new String(buf.asSlice(0, 2L * Math.max(0, n)).toArray(java.lang.foreign.ValueLayout.JAVA_BYTE), java.nio.charset.StandardCharsets.UTF_16LE);
            return title.equals(windowTitle) && inside(d, button, scale) && inside(u, button, scale);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean inside(Spot s, java.awt.Rectangle r, double scale) {
        double jx = (s.x - s.originX) / scale, jy = (s.y - s.originY) / scale;
        return jx >= r.x && jx < r.x + r.width && jy >= r.y && jy < r.y + r.height;
    }

    /** True when the most recent left press and release were both physical and happened in the last 2 seconds. */
    public static boolean lastClickWasPhysical() {
        long now = System.nanoTime();
        return installed && !downInjected && !upInjected && now - downAt < 2_000_000_000L && now - upAt < 2_000_000_000L && upAt >= downAt;
    }
}
