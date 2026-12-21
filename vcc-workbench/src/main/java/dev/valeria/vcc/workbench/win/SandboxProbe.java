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
            out(action, "DENIED " + t);
        }
        System.out.flush();
    }

    private static String cmd() {
        return System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\cmd.exe";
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
