package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

/** Hard limits Windows enforces on a whole job (every process in it, together). */
public record Limits(long memoryMb, int cpuPercent, int maxProcesses) {
    /** Gradle client + one forked daemon (-Xmx3g) + test workers, with room for metaspace and native memory. */
    public static final Limits BUILD = new Limits(6144, 75, 32);

    /** A server's heap plus room for the JVM's own memory (metaspace, threads, native buffers). */
    public static Limits server(int heapMb) {
        return new Limits(heapMb + 1536L, 75, 16);
    }

    public void check() throws WorkbenchException {
        if (memoryMb < 256 || memoryMb > 32768) throw new WorkbenchException("Memory limit must be 256 to 32768 MB, got " + memoryMb + ".");
        if (cpuPercent < 1 || cpuPercent > 100) throw new WorkbenchException("CPU limit must be 1 to 100 %, got " + cpuPercent + ".");
        if (maxProcesses < 1 || maxProcesses > 256) throw new WorkbenchException("Process limit must be 1 to 256, got " + maxProcesses + ".");
    }
}
