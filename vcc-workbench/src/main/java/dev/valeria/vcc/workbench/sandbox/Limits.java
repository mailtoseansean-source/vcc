package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

/** Hard limits Windows enforces on a whole job (every process in it, together). */
public record Limits(long memoryMb, int cpuPercent, int maxProcesses, long diskMb) {
    /**
     * Gradle client + one forked daemon (-Xmx3g) + test workers, with room for metaspace and native memory.
     * Disk: the project, its own Gradle home (Gradle itself and dependencies) and temp, together.
     */
    public static final Limits BUILD = new Limits(6144, 75, 32, 15_360);

    /** A server's heap plus room for the JVM's own memory (metaspace, threads, native buffers); worlds up to ~10 GB. */
    public static Limits server(int heapMb) {
        return new Limits(heapMb + 1536L, 75, 16, 10_240);
    }

    /** Default disk limit of 10 GB. */
    public Limits(long memoryMb, int cpuPercent, int maxProcesses) {
        this(memoryMb, cpuPercent, maxProcesses, 10_240);
    }

    public void check() throws WorkbenchException {
        if (memoryMb < 256 || memoryMb > 32768) throw new WorkbenchException("Memory limit must be 256 to 32768 MB, got " + memoryMb + ".");
        if (cpuPercent < 1 || cpuPercent > 100) throw new WorkbenchException("CPU limit must be 1 to 100 %, got " + cpuPercent + ".");
        if (diskMb < 16 || diskMb > 512_000) throw new WorkbenchException("Disk limit must be 16 to 512000 MB, got " + diskMb + ".");
        if (maxProcesses < 1 || maxProcesses > 256) throw new WorkbenchException("Process limit must be 1 to 256, got " + maxProcesses + ".");
    }
}
