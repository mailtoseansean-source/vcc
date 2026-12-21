package dev.valeria.vcc.workbench.win;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static dev.valeria.vcc.workbench.win.Win32.*;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * Runs INSIDE the sandbox and tries one thing that should (or, for controls, should not) be blocked.
 * Prints one "PROBE <action> OK|DENIED ..." line. Everything it touches is test data made for the purpose.
 */
public final class SandboxProbe {
    /** True only for a refusal by Windows: access denied, a missing privilege, or a blocked name lookup or socket. */
    static boolean denied(Throwable t) {
        if (t instanceof java.nio.file.AccessDeniedException || t instanceof java.net.UnknownHostException || t instanceof SecurityException) return true;
        String m = String.valueOf(t.getMessage()).toLowerCase(java.util.Locale.ROOT);
        if (t instanceof java.nio.file.FileSystemException f) {
            String r = String.valueOf(f.getReason()).toLowerCase(java.util.Locale.ROOT);
            return r.contains("denied") || r.contains("privilege") || m.contains("access is denied");
        }
        if (t instanceof java.net.SocketException) return m.contains("denied") || m.contains("forbidden") || m.contains("permission");
        if (t instanceof IOException) return m.contains("access is denied");
        return false;
    }

    public static void main(String[] a) throws Exception {
        String action = a[0];
        try {
            switch (action) {
                case "write" -> {
                    Files.writeString(Path.of(a[1]), "probe");
                    out(action, "OK");
                }
                case "read" -> out(action, "OK " + Files.readString(Path.of(a[1])).length() + " chars");
                case "list" -> {
                    try (var s = Files.list(Path.of(a[1]))) {
                        out(action, "OK " + s.count() + " entries");
                    }
                }
                case "realpath" -> out(action, "OK " + Path.of(a[1]).toRealPath());
                case "env" -> out(action, "KEYS " + String.join(",", new TreeSet<>(System.getenv().keySet())));
                case "exec" -> {
                    Process p = new ProcessBuilder(List.of(a).subList(1, a.length)).redirectErrorStream(true).start();
                    String o = new String(p.getInputStream().readAllBytes());
                    out(action, "EXIT " + p.waitFor() + " OUTPUT " + o.replace('\n', ' ').replace('\r', ' '));
                }
                case "connect" -> {
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress(a[1], Integer.parseInt(a[2])), 5000);
                        out(action, "OK connected");
                    }
                }
                case "alloc" -> {
                    int mb = Integer.parseInt(a[1]);
                    List<byte[]> keep = new ArrayList<>();
                    for (int i = 0; i < mb / 64; i++) {
                        byte[] b = new byte[64 * 1024 * 1024];
                        for (int j = 0; j < b.length; j += 4096) b[j] = 1;
                        keep.add(b);
                        System.out.println("allocated " + (i + 1) * 64 + " MB");
                    }
                    out(action, "OK " + keep.size() * 64 + " MB");
                }
                case "spin" -> {
                    int threads = Integer.parseInt(a[1]);
                    long ms = Long.parseLong(a[2]);
                    long end = System.currentTimeMillis() + ms;
                    long wallStart = System.nanoTime();
                    List<Thread> ts = new ArrayList<>();
                    for (int i = 0; i < threads; i++) {
                        Thread t = new Thread(() -> {
                            long x = 0;
                            while (System.currentTimeMillis() < end) x++;
                            if (x == 42) System.out.print("");
                        });
                        t.start();
                        ts.add(t);
                    }
                    for (Thread t : ts) t.join();
                    long wall = (System.nanoTime() - wallStart) / 1_000_000;
                    long cpu = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime() / 1_000_000;
                    out(action, "CPU " + cpu + " WALL " + wall + " CORES " + Runtime.getRuntime().availableProcessors());
                }
                case "children" -> {
                    int n = Integer.parseInt(a[1]);
                    int started = 0;
                    List<Process> ps = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        try {
                            ps.add(new ProcessBuilder(cmd(), "/d", "/c", "for /l %i in (1,1,400000) do @rem").start());
                            started++;
                        } catch (IOException e) {
                            System.out.println("child " + i + " refused: " + e.getMessage());
                        }
                    }
                    out(action, "STARTED " + started);
                    for (Process p : ps) p.destroyForcibly();
                }
                case "detach", "detach-exit" -> {
                    // A truly detached child: no console, its own process group, not a Java-managed Process.
                    long pid = startDetached(cmd() + " /d /c for /l %i in (1,1,2000000000) do @rem");
                    out("child", "PID " + pid);
                    if (action.equals("detach")) Thread.sleep(120_000);
                }
                case "sleep" -> {
                    out(action, "SLEEPING");
                    Thread.sleep(Long.parseLong(a[1]));
                }
                case "clipboard" -> clipboard();
                case "screen" -> screen();
                case "keys" -> keys();
                case "windows" -> windows();
                case "self-loopback" -> {
                    try (ServerSocket ss = new ServerSocket()) {
                        ss.bind(new InetSocketAddress("127.0.0.1", 0));
                        ss.setSoTimeout(5000);
                        try (Socket c = new Socket()) {
                            c.connect(new InetSocketAddress("127.0.0.1", ss.getLocalPort()), 5000);
                            try (Socket s = ss.accept()) {
                                out(action, "OK same-sandbox loopback works");
                            }
                        }
                    }
                }
                case "unix-listen" -> {
                    Path sock = Path.of(a[1]);
                    Files.deleteIfExists(sock);
                    try (var ch = java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
                        ch.bind(java.net.UnixDomainSocketAddress.of(sock));
                        out("unix", "LISTENING");
                        try (var c = ch.accept()) {
                            out(action, "ACCEPTED");
                        }
                    }
                }
                case "tempfile" -> {
                    StringBuilder r = new StringBuilder();
                    try {
                        java.io.File f = java.io.File.createTempFile("vcc", ".tmp", new java.io.File(a[1]));
                        r.append("io.createTempFile OK ").append(f).append("; ");
                    } catch (Throwable t) {
                        r.append("io.createTempFile FAIL ").append(t.getMessage()).append("; ");
                    }
                    try {
                        r.append("nio.createTempFile OK ").append(Files.createTempFile(Path.of(a[1]), "vcc", ".tmp")).append("; ");
                    } catch (Throwable t) {
                        r.append("nio.createTempFile FAIL ").append(t.getMessage()).append("; ");
                    }
                    try (var o = new java.io.FileOutputStream(new java.io.File(a[1], "io-write.txt"))) {
                        o.write(1);
                        r.append("io.FileOutputStream OK; ");
                    } catch (Throwable t) {
                        r.append("io.FileOutputStream FAIL ").append(t.getMessage()).append("; ");
                    }
                    try {
                        r.append("io.canonical ").append(new java.io.File(a[1]).getCanonicalPath()).append("; ");
                    } catch (Throwable t) {
                        r.append("io.canonical FAIL ").append(t.getMessage()).append("; ");
                    }
                    out(action, r.toString());
                }
                case "symlink" -> {
                    Files.createSymbolicLink(Path.of(a[1]), Path.of(a[2]));
                    out(action, "OK created " + a[1]);
                }
                case "hardlink" -> {
                    Files.createLink(Path.of(a[1]), Path.of(a[2]));
                    out(action, "OK created " + a[1]);
                }
                case "resolve" -> out(action, "OK " + java.net.InetAddress.getByName(a[1]).getHostAddress());
                case "breakaway" -> breakaway();
                case "listen" -> {
                    try (ServerSocket ss = new ServerSocket()) {
                        ss.bind(new InetSocketAddress("127.0.0.1", 0));
                        ss.setSoTimeout(15000);
                        out("listen", "PORT " + ss.getLocalPort());
                        try (Socket s = ss.accept()) {
                            out(action, "ACCEPTED");
                        }
                    }
                }
                default -> out(action, "UNKNOWN");
            }
        } catch (Throwable t) {
            // DENIED only when Windows actually refused; any other failure is an ERROR, which no check counts as a pass.
            out(action, (denied(t) ? "DENIED " : "ERROR ") + t);
        }
        System.out.flush();
    }

    private static String cmd() {
        return System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\cmd.exe";
    }

    // ---- desktop probes (user32 / gdi32) ----
    private static final java.lang.foreign.Linker L = java.lang.foreign.Linker.nativeLinker();
    private static final java.lang.foreign.SymbolLookup USER32 = java.lang.foreign.SymbolLookup.libraryLookup("user32", Arena.global());
    private static final java.lang.foreign.SymbolLookup GDI32 = java.lang.foreign.SymbolLookup.libraryLookup("gdi32", Arena.global());

    private static java.lang.invoke.MethodHandle u(String n, java.lang.foreign.FunctionDescriptor fd) {
        return L.downcallHandle(USER32.find(n).orElseThrow(), fd);
    }

    private static java.lang.invoke.MethodHandle g(String n, java.lang.foreign.FunctionDescriptor fd) {
        return L.downcallHandle(GDI32.find(n).orElseThrow(), fd);
    }

    private static final java.lang.foreign.ValueLayout.OfInt I = JAVA_INT;
    private static final java.lang.foreign.AddressLayout P = java.lang.foreign.ValueLayout.ADDRESS;

    /** The job blocks clipboard reads (UI restriction); this tries anyway. */
    private static void clipboard() throws Throwable {
        int open = (int) u("OpenClipboard", java.lang.foreign.FunctionDescriptor.of(I, P)).invoke(MemorySegment.NULL);
        if (open == 0) {
            out("clipboard", "DENIED OpenClipboard refused");
            return;
        }
        try {
            MemorySegment h = (MemorySegment) u("GetClipboardData", java.lang.foreign.FunctionDescriptor.of(P, I)).invoke(13); // CF_UNICODETEXT
            out("clipboard", isNull(h) ? "DENIED no data readable" : "OK read clipboard data");
        } finally {
            int ignored = (int) u("CloseClipboard", java.lang.foreign.FunctionDescriptor.of(I)).invoke();
        }
    }

    /** Copies a block of the screen into memory and checks whether any pixel came back non-black. */
    private static void screen() throws Throwable {
        MemorySegment screen = (MemorySegment) u("GetDC", java.lang.foreign.FunctionDescriptor.of(P, P)).invoke(MemorySegment.NULL);
        if (isNull(screen)) {
            out("screen", "DENIED GetDC(NULL) refused");
            return;
        }
        MemorySegment mem = (MemorySegment) g("CreateCompatibleDC", java.lang.foreign.FunctionDescriptor.of(P, P)).invoke(screen);
        MemorySegment bmp = (MemorySegment) g("CreateCompatibleBitmap", java.lang.foreign.FunctionDescriptor.of(P, P, I, I)).invoke(screen, 200, 200);
        MemorySegment old = (MemorySegment) g("SelectObject", java.lang.foreign.FunctionDescriptor.of(P, P, P)).invoke(mem, bmp);
        int ok = (int) g("BitBlt", java.lang.foreign.FunctionDescriptor.of(I, P, I, I, I, I, P, I, I, I)).invoke(mem, 0, 0, 200, 200, screen, 0, 0, 0x00CC0020);
        int nonBlack = 0;
        var getPixel = g("GetPixel", java.lang.foreign.FunctionDescriptor.of(I, P, I, I));
        for (int y = 0; y < 200; y += 10) for (int x = 0; x < 200; x += 10) if ((int) getPixel.invoke(mem, x, y) != 0) nonBlack++;
        g("SelectObject", java.lang.foreign.FunctionDescriptor.of(P, P, P)).invoke(mem, old);
        g("DeleteObject", java.lang.foreign.FunctionDescriptor.of(I, P)).invoke(bmp);
        g("DeleteDC", java.lang.foreign.FunctionDescriptor.of(I, P)).invoke(mem);
        u("ReleaseDC", java.lang.foreign.FunctionDescriptor.of(I, P, P)).invoke(MemorySegment.NULL, screen);
        out("screen", ok == 0 ? "DENIED BitBlt failed" : nonBlack == 0 ? "DENIED copy returned only black" : "OK captured " + nonBlack + "/400 non-black pixels");
    }

    /** Polls the keyboard state a few times; any key reported down means it can watch typing. */
    private static void keys() throws Throwable {
        var gaks = u("GetAsyncKeyState", java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.JAVA_SHORT, I));
        int seen = 0;
        for (int round = 0; round < 20; round++) {
            for (int vk = 8; vk < 256; vk++) if (((short) gaks.invoke(vk) & 0x8000) != 0) seen++;
            Thread.sleep(50);
        }
        out("keys", seen == 0 ? "NONE no key state visible (can't tell blocked from idle)" : "OK saw " + seen + " key-down states");
    }

    /** Counts top-level windows it can see, then tries to post a harmless message to each (WM_NULL). */
    private static void windows() throws Throwable {
        var enumCb = java.lang.invoke.MethodHandles.lookup().findStatic(SandboxProbe.class, "countWindow",
                java.lang.invoke.MethodType.methodType(int.class, MemorySegment.class, long.class));
        MemorySegment cb = L.upcallStub(enumCb, java.lang.foreign.FunctionDescriptor.of(I, P, java.lang.foreign.ValueLayout.JAVA_LONG), Arena.global());
        u("EnumWindows", java.lang.foreign.FunctionDescriptor.of(I, P, java.lang.foreign.ValueLayout.JAVA_LONG)).invoke(cb, 0L);
        out("windows", "SEEN " + WINDOWS.size() + " POSTED " + posted);
    }

    private static final List<Long> WINDOWS = new ArrayList<>();
    private static int posted;

    private static int countWindow(MemorySegment hwnd, long param) {
        WINDOWS.add(hwnd.address());
        try {
            int ok = (int) u("PostMessageW", java.lang.foreign.FunctionDescriptor.of(I, P, I, java.lang.foreign.ValueLayout.JAVA_LONG, java.lang.foreign.ValueLayout.JAVA_LONG))
                    .invoke(hwnd, 0, 0L, 0L); // WM_NULL does nothing
            if (ok != 0) posted++;
        } catch (Throwable ignored) {
            // counted as not posted
        }
        return 1;
    }

    private static long startDetached(String commandLine) throws Throwable {
        try (Arena ar = Arena.ofConfined()) {
            MemorySegment st = ar.allocate(CAPTURE);
            MemorySegment si = ar.allocate(104, 8);
            si.set(JAVA_INT, 0, 104);
            MemorySegment pi = ar.allocate(PROCESS_INFORMATION_SIZE, 8);
            int detached = 0x00000008, newGroup = 0x00000200;
            int ok = (int) CreateProcessW.invoke(st, MemorySegment.NULL, wstr(ar, commandLine), MemorySegment.NULL, MemorySegment.NULL,
                    0, detached | newGroup, MemorySegment.NULL, MemorySegment.NULL, si, pi);
            if (ok == 0) throw new IllegalStateException("CreateProcessW failed: " + lastError(st));
            closeQuietly(pi.get(java.lang.foreign.ValueLayout.ADDRESS, 0));
            closeQuietly(pi.get(java.lang.foreign.ValueLayout.ADDRESS, 8));
            return Integer.toUnsignedLong(pi.get(JAVA_INT, 16));
        }
    }

    /** Tries to start a process outside the job. The job doesn't allow breakaway, so Windows must refuse. */
    private static void breakaway() throws Throwable {
        try (Arena ar = Arena.ofConfined()) {
            MemorySegment st = ar.allocate(CAPTURE);
            MemorySegment si = ar.allocate(104, 8);
            si.set(JAVA_INT, 0, 104);
            MemorySegment pi = ar.allocate(PROCESS_INFORMATION_SIZE, 8);
            int ok = (int) CreateProcessW.invoke(st, MemorySegment.NULL, wstr(ar, cmd() + " /d /c exit 0"), MemorySegment.NULL, MemorySegment.NULL,
                    0, CREATE_BREAKAWAY_FROM_JOB | CREATE_NO_WINDOW, MemorySegment.NULL, MemorySegment.NULL, si, pi);
            if (ok == 0) {
                out("breakaway", "DENIED error " + lastError(st));
            } else {
                out("breakaway", "OK escaped the job (pid " + Integer.toUnsignedLong(pi.get(JAVA_INT, 16)) + ")");
                closeQuietly(pi.get(java.lang.foreign.ValueLayout.ADDRESS, 0));
                closeQuietly(pi.get(java.lang.foreign.ValueLayout.ADDRESS, 8));
            }
        }
    }

    private static void out(String action, String result) {
        System.out.println("PROBE " + action + " " + result);
    }
}
