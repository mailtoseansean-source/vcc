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
    private static volatile boolean downInjected = true, upInjected = true;
    private static volatile boolean installed;

    private PhysicalClickGuard() {}

    private static MethodHandle u(String n, FunctionDescriptor fd) {
        return L.downcallHandle(USER32.find(n).orElseThrow(), fd);
    }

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
            int flags = lParam.reinterpret(32).get(JAVA_INT, 12);
            boolean injected = (flags & (LLMHF_INJECTED | LLMHF_LOWER_IL_INJECTED)) != 0;
            if (wParam == WM_LBUTTONDOWN) {
                downInjected = injected;
                downAt = System.nanoTime();
            } else {
                upInjected = injected;
                upAt = System.nanoTime();
            }
        }
        try {
            return (long) u("CallNextHookEx", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS))
                    .invoke(MemorySegment.NULL, code, wParam, lParam);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** For tests: whether the hook has seen any left press yet, and whether that press was flagged injected. */
    static String lastSeen() {
        return downAt == 0 ? "none" : (downInjected ? "injected" : "physical");
    }

    /** True when the most recent left press and release were both physical and happened in the last 2 seconds. */
    public static boolean lastClickWasPhysical() {
        long now = System.nanoTime();
        return installed && !downInjected && !upInjected && now - downAt < 2_000_000_000L && now - upAt < 2_000_000_000L && upAt >= downAt;
    }
}
