package dev.valeria.vcc.workbench.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;

/** A started process tree. Output is stdout and stderr together. */
public interface Proc extends AutoCloseable {
    InputStream output();

    /** The process's stdin. */
    OutputStream input();

    /** True when the main process has ended. */
    boolean waitFor(Duration max) throws InterruptedException;

    /** Exit code of the main process; only valid after waitFor returned true. */
    int exitCode();

    long pid();

    /** Ends the whole tree: every process the job started, however far it detached. */
    void kill();

    /** What is actually enforced for this process, in plain words. */
    String enforcement();

    /**
     * Folders outside its granted ones that the process can still fill, such as an AppContainer's own profile
     * storage. They count toward the job's disk limit.
     */
    default java.util.List<java.nio.file.Path> extraStorage() {
        return java.util.List.of();
    }

    /** After close(): true once every process of the job is confirmed gone. */
    default boolean allGone() {
        return true;
    }

    /** Peak memory and similar facts, or "" if unknown. */
    default String stats() {
        return "";
    }

    /** Releases handles. With a Windows job this also ends any process still in the job. */
    @Override void close() throws IOException;
}
