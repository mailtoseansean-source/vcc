package dev.valeria.vcc.workbench.sandbox;

/**
 * Held while a sandboxed child's pipe ends are inheritable and while the helper starts any other process,
 * so an unrelated child (icacls, the Allow window) can never inherit a sandbox's pipe ends.
 */
public final class LaunchLock {
    public static final Object LOCK = new Object();

    private LaunchLock() {}
}
