package dev.valeria.vcc.workbench.win;

import dev.valeria.vcc.workbench.WorkbenchException;
import dev.valeria.vcc.workbench.sandbox.LaunchSpec;
import dev.valeria.vcc.workbench.sandbox.Launcher;
import dev.valeria.vcc.workbench.sandbox.Limits;
import dev.valeria.vcc.workbench.sandbox.Proc;
import dev.valeria.vcc.workbench.sandbox.SandboxEnv;
import dev.valeria.vcc.workbench.sandbox.WinCommandLine;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.valeria.vcc.workbench.win.Win32.*;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Starts every job in a Windows AppContainer (file, registry and network isolation) inside its own Job Object
 * (hard memory, CPU and process-count limits, no breakaway, kill on close).
 *
 * <p>Order, so nothing runs before the limits apply: create the job and set and re-read its limits; create the
 * process SUSPENDED in its AppContainer with only its three pipe ends inheritable; assign it to the job; check
 * IsProcessInJob; then resume it. Any failure ends the process and throws: nothing is ever started without the
 * sandbox (fail closed, no fallback to a weaker mode).
 */
public final class WinSandboxLauncher implements Launcher {
    private static final String INTERNET_CLIENT_SID = "S-1-15-3-1";
    /** Custom capability every VCC sandbox has; it is granted only "list names" on the parents of granted folders. */
    static final String PARENT_LIST_CAPABILITY = "vccworkbenchparentlist";
    private final String parentListCapability;
    private final Path workspace;

    /**
     * Sandboxed processes run on their own desktop, never the one Sean sees, so they can't capture his screen or
     * see his windows. Only SYSTEM, administrators, the interactive user and VCC sandboxes may use it; it is
     * labelled low integrity so AppContainer processes can draw on it. The handle stays open for the helper's life.
     */
    // A fresh random name each time: CreateDesktopW opens an existing desktop of the same name and ignores our
    // permissions, so a name another program could guess and create first must not be used.
    private final String desktopName = "vcc-sandbox-" + new java.math.BigInteger(128, new java.security.SecureRandom()).toString(16);
    private MemorySegment desktop;
    /** Tests only: extra capability SIDs to add (for example to try loopback rules). */
    List<String> extraCapabilities = List.of();
    private String parentListSid;
    private final Grants grants;
    private final String systemRoot;

    public WinSandboxLauncher(Path grantsFile, Path workspace) throws IOException {
        this(grantsFile, workspace, PARENT_LIST_CAPABILITY);
    }

    /** Tests: a separate parent-list capability, so experiments don't share grants with the real one. */
    WinSandboxLauncher(Path grantsFile, Path workspace, String parentListCapability) throws IOException {
        this.parentListCapability = parentListCapability;
        this.workspace = workspace.toAbsolutePath().normalize();
        String root = System.getenv("SystemRoot");
        this.systemRoot = root == null ? "C:\\Windows" : root;
        this.grants = new Grants(grantsFile, systemRoot, this.workspace);
    }

    @Override public String describe() {
        return "Windows AppContainer + Job Object (enforced by Windows: only granted folders, network only when allowed, hard memory/CPU/process limits, no breakaway, kill on close) on a private desktop";
    }

    @Override public String setupNeeded(Path ws) {
        try {
            // Read-only: this only looks. Nothing outside VCC is ever changed without Sean running the grant command.
            List<Path> missing = ParentListSetup.missing(ws, parentListSid());
            if (missing.isEmpty()) return "";
            return "One-time step needed for " + missing + ": sandboxes may list folder names (not open files) there. Nothing sandboxed starts until then.\n"
                    + "  See exactly what changes (changes nothing, normal terminal): " + ParentListSetup.command(ws, "plan") + "\n"
                    + "  Apply (Claude gives you these steps one at a time):\n"
                    + "    1. In an administrator terminal, copy the jar to C:\\Program Files\\VCC Workbench\\ (only admins can change files there).\n"
                    + "    2. Check that copy with Windows itself: certutil -hashfile <copy> SHA256. Compare it with the checksum you were given.\n"
                    + "    3. Run from that copy: ... --parent-list grant --expect-sha256 <checksum>\n"
                    + "  Undo, in an administrator terminal, from the same copy: ... --parent-list revoke --expect-sha256 <checksum>";
        } catch (Throwable t) {
            return "Couldn't check the parent folders: " + t.getMessage();
        }
    }

    @Override public String selfTest(Path workspace) throws Exception {
        return new SelfTest(this, workspace).run();
    }

    private static final class Live {
        int count;
        java.util.Set<Path> folders = java.util.Set.of();
    }

    /** Sandboxes with a running process, and the writable folders they were given. */
    private final Map<String, Live> live = new java.util.HashMap<>();

    private static java.util.Set<Path> normal(List<Path> paths) {
        java.util.Set<Path> out = new java.util.HashSet<>();
        for (Path p : paths) out.add(p.toAbsolutePath().normalize());
        return out;
    }

    private void track(LaunchSpec spec, WinProc proc) {
        synchronized (live) {
            Live l = live.computeIfAbsent(spec.sandboxName(), k -> new Live());
            if (l.count++ == 0) l.folders = normal(spec.readWrite());
        }
        proc.onClosed = () -> {
            synchronized (live) {
                Live l = live.get(spec.sandboxName());
                if (l != null && --l.count == 0) live.remove(spec.sandboxName());
            }
        };
    }

    @Override public Proc launch(LaunchSpec realSpec) throws WorkbenchException, IOException {
        realSpec.check();
        // Windows points an AppContainer's temp folder at %LOCALAPPDATA%\\Packages\\<name>\\AC\\Temp. LOCALAPPDATA is inside
        // the sandbox's own home, so make that folder exist (Java and Gradle refuse to start without it).
        Path acTemp = realSpec.home().resolve("AppData").resolve("Local").resolve("Packages").resolve(realSpec.sandboxName()).resolve("AC").resolve("Temp");
        dev.valeria.vcc.workbench.sandbox.Links.requireNone(realSpec.home(), acTemp);
        boolean busy; // another process already runs in this sandbox (the join relay beside its server)
        synchronized (live) {
            busy = live.containsKey(realSpec.sandboxName());
            if (busy && !live.get(realSpec.sandboxName()).folders.containsAll(normal(realSpec.readWrite()))) {
                throw new WorkbenchException("Sandbox " + realSpec.sandboxName() + " is running, so no new writable folder can be added to it.");
            }
        }
        // While sandboxed code runs it could swap folders under us, so nothing is created or granted in its folders then.
        if (!busy) java.nio.file.Files.createDirectories(acTemp);
        for (Path p : realSpec.readWrite()) {
            if (!p.toAbsolutePath().normalize().startsWith(workspace)) throw new WorkbenchException(p + " is outside the workspace; sandboxes only write inside it.");
        }
        LaunchSpec spec = realSpec;
        String cmdline = WinCommandLine.build(spec.command(), systemRoot);
        Map<String, String> env = SandboxEnv.build(System.getenv(), spec.home(), spec.tmp(), spec.env());
        String block = SandboxEnv.block(env);
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment sid = containerSid(a, spec.sandboxName());
            try {
                String sidString = sidString(a, st, sid);
                if (!busy) for (Path p : spec.readWrite()) grants.ensure(sidString, p, true);
                for (Path p : spec.readOnly()) grants.ensure(sidString, p, false);
                String capSid = parentListSid();
                if (!busy) for (Path p : spec.readWrite()) grants.ensureParents(capSid, sidString, p);
                for (Path p : spec.readOnly()) grants.ensureParents(capSid, sidString, p);
                Path storage = containerFolder(a, sidString);
                WinProc proc = (WinProc) start(a, st, sid, spec, cmdline, block);
                proc.storage = storage;
                track(spec, proc);
                return proc;
            } finally {
                FreeSid.invoke(sid);
            }
        } catch (WinError e) {
            throw new WorkbenchException("The sandbox couldn't be set up, so nothing was started: " + e.getMessage());
        } catch (WorkbenchException | IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new WorkbenchException("The sandbox couldn't be set up, so nothing was started: " + t);
        }
    }

    private synchronized void ensureDesktop() throws Throwable {
        if (desktop != null) return;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment psd = a.allocate(ADDRESS);
            check(st, "ConvertStringSecurityDescriptorToSecurityDescriptorW", (int) ConvertStringSecurityDescriptorToSecurityDescriptorW.invoke(st,
                    // Only VCC sandboxes (they all carry the VCC capability) may use this desktop, not every AppContainer app on the PC.
                    wstr(a, "D:P(A;;GA;;;SY)(A;;GA;;;BA)(A;;GA;;;IU)(A;;GA;;;" + parentListSid() + ")S:(ML;;NW;;;LW)"), 1, psd, MemorySegment.NULL));
            MemorySegment sd = psd.get(ADDRESS, 0);
            try {
                MemorySegment sa = a.allocate(SECURITY_ATTRIBUTES_SIZE, 8);
                sa.set(JAVA_INT, 0, (int) SECURITY_ATTRIBUTES_SIZE);
                sa.set(ADDRESS, 8, sd);
                MemorySegment h = (MemorySegment) CreateDesktopW.invoke(st, wstr(a, desktopName), MemorySegment.NULL, MemorySegment.NULL, 0, 0x10000000, sa);
                if (isNull(h)) throw fail("CreateDesktopW", lastError(st));
                desktop = h;
            } finally {
                MemorySegment ignored = (MemorySegment) LocalFree.invoke(st, sd);
            }
        }
    }

    /** SID string of the shared parent-listing capability. */
    public synchronized String parentListSid() throws Throwable {
        if (parentListSid != null) return parentListSid;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment groups = a.allocate(ADDRESS), groupCount = a.allocate(JAVA_INT), caps = a.allocate(ADDRESS), capCount = a.allocate(JAVA_INT);
            check(st, "DeriveCapabilitySidsFromName", (int) DeriveCapabilitySidsFromName.invoke(st, wstr(a, parentListCapability), groups, groupCount, caps, capCount));
            MemorySegment capArr = caps.get(ADDRESS, 0).reinterpret(8L * Math.max(1, capCount.get(JAVA_INT, 0)));
            MemorySegment grpArr = groups.get(ADDRESS, 0).reinterpret(8L * Math.max(1, groupCount.get(JAVA_INT, 0)));
            try {
                if (capCount.get(JAVA_INT, 0) < 1) throw new WinError("DeriveCapabilitySidsFromName returned no capability SID", 0);
                parentListSid = sidString(a, st, capArr.get(ADDRESS, 0));
                return parentListSid;
            } finally {
                for (int i = 0; i < capCount.get(JAVA_INT, 0); i++) LocalFree.invoke(st, capArr.get(ADDRESS, 8L * i));
                for (int i = 0; i < groupCount.get(JAVA_INT, 0); i++) LocalFree.invoke(st, grpArr.get(ADDRESS, 8L * i));
                LocalFree.invoke(st, caps.get(ADDRESS, 0));
                LocalFree.invoke(st, groups.get(ADDRESS, 0));
            }
        }
    }

    /**
     * The AppContainer's own storage folder (%LOCALAPPDATA%\\Packages\\<name> of the real user). The sandbox can
     * write there, so it counts toward the disk limit; it is removed when the sandbox's last job ends.
     * Fails closed: if Windows won't say where it is, nothing starts.
     */
    private static Path containerFolder(Arena a, String sidString) throws Throwable {
        MemorySegment out = a.allocate(ADDRESS);
        int hr = (int) GetAppContainerFolderPath.invoke(wstr(a, sidString), out);
        if (hr != 0) throw new WinError("GetAppContainerFolderPath failed (HRESULT 0x" + Integer.toHexString(hr) + ")", hr);
        MemorySegment p = out.get(ADDRESS, 0);
        try {
            return Path.of(readWstr(p));
        } finally {
            CoTaskMemFree.invoke(p);
        }
    }

    /** Deletes the AppContainer profile (its registry hive and storage folder). Only VCC-made names. */
    static void deleteProfile(String name) {
        if (!name.startsWith("vcc.")) return;
        try (Arena a = Arena.ofConfined()) {
            int hr = (int) DeleteAppContainerProfile.invoke(wstr(a, name));
            if (hr != 0) System.err.println("[vcc-workbench] DeleteAppContainerProfile(" + name + ") returned 0x" + Integer.toHexString(hr));
        } catch (Throwable t) {
            System.err.println("[vcc-workbench] couldn't delete sandbox profile " + name + ": " + t);
        }
    }

    /** The named sandbox's SID as text (S-1-15-2-...). */
    static String boxSidString(String name) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment sid = containerSid(a, name);
            try {
                return sidString(a, st, sid);
            } finally {
                FreeSid.invoke(sid);
            }
        }
    }

    /** Where the named sandbox's own storage folder is (its profile is created if missing). */
    static Path storageFolder(String name) throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment sid = containerSid(a, name);
            try {
                return containerFolder(a, sidString(a, st, sid));
            } finally {
                FreeSid.invoke(sid);
            }
        }
    }

    Path grantsManifest() {
        return grants.manifest();
    }

    /** Removes every permission entry the helper ever added (from its manifest). */
    public String revokeAllGrants() throws IOException {
        return grants.revokeAll();
    }

    @Override public void release(String sandboxName) {
        deleteProfile(sandboxName);
    }

    /** Profiles left by a crash: one per folder in VCC\\sandboxes (the selftest and probe names too). */
    @Override public void cleanupStale(Path ws) {
        Path boxes = ws.resolve("sandboxes");
        if (!java.nio.file.Files.isDirectory(boxes, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (var s = java.nio.file.Files.list(boxes)) {
            for (Path p : s.toList()) deleteProfile(p.getFileName().toString());
        } catch (IOException e) {
            System.err.println("[vcc-workbench] couldn't list old sandboxes: " + e.getMessage());
        }
    }

    /** The AppContainer's SID, creating its profile on first use. Free with FreeSid. */
    private static MemorySegment containerSid(Arena a, String name) throws Throwable {
        MemorySegment out = a.allocate(ADDRESS);
        MemorySegment n = wstr(a, name);
        int hr = (int) CreateAppContainerProfile.invoke(n, wstr(a, "VCC sandbox " + name), wstr(a, "VCC workbench sandbox for one project or test server"),
                MemorySegment.NULL, 0, out);
        if (hr == HRESULT_ALREADY_EXISTS) hr = (int) DeriveAppContainerSidFromAppContainerName.invoke(n, out);
        if (hr != 0) throw new WinError("CreateAppContainerProfile failed (HRESULT 0x" + Integer.toHexString(hr) + ")", hr);
        MemorySegment sid = out.get(ADDRESS, 0);
        if (isNull(sid)) throw new WinError("CreateAppContainerProfile returned no SID", 0);
        return sid;
    }

    private static String sidString(Arena a, MemorySegment st, MemorySegment sid) throws Throwable {
        MemorySegment out = a.allocate(ADDRESS);
        int ok = (int) ConvertSidToStringSidW.invoke(st, sid, out);
        if (ok == 0) throw fail("ConvertSidToStringSidW", lastError(st));
        MemorySegment s = out.get(ADDRESS, 0);
        try {
            return readWstr(s);
        } finally {
            MemorySegment ignored = (MemorySegment) LocalFree.invoke(st, s);
        }
    }

    private Proc start(Arena a, MemorySegment st, MemorySegment sid, LaunchSpec spec, String cmdline, String envBlock) throws Throwable {
        List<MemorySegment> cleanup = new ArrayList<>();
        MemorySegment job = (MemorySegment) CreateJobObjectW.invoke(st, MemorySegment.NULL, MemorySegment.NULL);
        if (isNull(job)) throw fail("CreateJobObjectW", lastError(st));
        cleanup.add(job);
        MemorySegment process = MemorySegment.NULL;
        boolean started = false;
        try {
            applyLimits(a, st, job, spec.limits());

            // Not inheritable at creation; the child's two ends become inheritable only inside LaunchLock, right
            // before CreateProcessW, so no other process the helper starts can pick them up.
            MemorySegment r = a.allocate(ADDRESS), w = a.allocate(ADDRESS);
            check(st, "CreatePipe", (int) CreatePipe.invoke(st, r, w, MemorySegment.NULL, 0));
            MemorySegment outRead = r.get(ADDRESS, 0), outWrite = w.get(ADDRESS, 0);
            cleanup.add(outRead);
            cleanup.add(outWrite);
            check(st, "CreatePipe", (int) CreatePipe.invoke(st, r, w, MemorySegment.NULL, 0));
            MemorySegment inRead = r.get(ADDRESS, 0), inWrite = w.get(ADDRESS, 0);
            cleanup.add(inRead);
            cleanup.add(inWrite);

            MemorySegment size = a.allocate(JAVA_LONG);
            int ignored = (int) InitializeProcThreadAttributeList.invoke(st, MemorySegment.NULL, 2, 0, size); // asks for the size
            MemorySegment attrs = a.allocate(size.get(JAVA_LONG, 0), 8);
            check(st, "InitializeProcThreadAttributeList", (int) InitializeProcThreadAttributeList.invoke(st, attrs, 2, 0, size));
            List<MemorySegment> capSids = new ArrayList<>();
            try {
                List<String> wanted = new ArrayList<>();
                wanted.add(parentListSid());
                if (spec.network()) wanted.add(INTERNET_CLIENT_SID);
                wanted.addAll(extraCapabilities);
                MemorySegment caps = a.allocate(SID_AND_ATTRIBUTES_SIZE * wanted.size(), 8);
                for (int i = 0; i < wanted.size(); i++) {
                    MemorySegment p = a.allocate(ADDRESS);
                    check(st, "ConvertStringSidToSidW", (int) ConvertStringSidToSidW.invoke(st, wstr(a, wanted.get(i)), p));
                    MemorySegment capSid = p.get(ADDRESS, 0);
                    capSids.add(capSid);
                    caps.set(ADDRESS, SID_AND_ATTRIBUTES_SIZE * i, capSid);
                    caps.set(JAVA_INT, SID_AND_ATTRIBUTES_SIZE * i + 8, SE_GROUP_ENABLED);
                }
                int capCount = wanted.size();
                MemorySegment sc = a.allocate(SECURITY_CAPABILITIES_SIZE, 8);
                sc.set(ADDRESS, 0, sid);
                sc.set(ADDRESS, 8, caps);
                sc.set(JAVA_INT, 16, capCount);
                check(st, "UpdateProcThreadAttribute(security capabilities)", (int) UpdateProcThreadAttribute.invoke(st, attrs, 0,
                        PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES, sc, SECURITY_CAPABILITIES_SIZE, MemorySegment.NULL, MemorySegment.NULL));
                MemorySegment handles = a.allocate(16, 8);
                handles.set(ADDRESS, 0, inRead);
                handles.set(ADDRESS, 8, outWrite);
                check(st, "UpdateProcThreadAttribute(handle list)", (int) UpdateProcThreadAttribute.invoke(st, attrs, 0,
                        PROC_THREAD_ATTRIBUTE_HANDLE_LIST, handles, 16L, MemorySegment.NULL, MemorySegment.NULL));

                MemorySegment si = a.allocate(STARTUPINFOEXW_SIZE, 8);
                si.set(JAVA_INT, 0, (int) STARTUPINFOEXW_SIZE);
                si.set(JAVA_INT, SI_FLAGS, STARTF_USESTDHANDLES);
                ensureDesktop();
                si.set(ADDRESS, 16, wstr(a, "WinSta0\\" + desktopName)); // lpDesktop
                si.set(ADDRESS, SI_STDIN, inRead);
                si.set(ADDRESS, SI_STDOUT, outWrite);
                si.set(ADDRESS, SI_STDERR, outWrite);
                si.set(ADDRESS, SI_ATTRLIST, attrs);
                MemorySegment pi = a.allocate(PROCESS_INFORMATION_SIZE, 8);
                int flags = CREATE_SUSPENDED | EXTENDED_STARTUPINFO_PRESENT | CREATE_UNICODE_ENVIRONMENT | CREATE_NO_WINDOW;
                MemorySegment cmdSeg = wstr(a, cmdline), envSeg = wstr(a, envBlock), dirSeg = wstr(a, spec.dir().toString());
                int ok;
                int createError;
                synchronized (dev.valeria.vcc.workbench.sandbox.LaunchLock.LOCK) {
                    check(st, "SetHandleInformation", (int) SetHandleInformation.invoke(st, inRead, HANDLE_FLAG_INHERIT, HANDLE_FLAG_INHERIT));
                    check(st, "SetHandleInformation", (int) SetHandleInformation.invoke(st, outWrite, HANDLE_FLAG_INHERIT, HANDLE_FLAG_INHERIT));
                    ok = (int) CreateProcessW.invoke(st, MemorySegment.NULL, cmdSeg, MemorySegment.NULL, MemorySegment.NULL,
                            1, flags, envSeg, dirSeg, si, pi);
                    createError = ok == 0 ? lastError(st) : 0;
                    // The child has its own copies now (or failed); the helper's copies go either way.
                    closeQuietly(inRead);
                    closeQuietly(outWrite);
                    cleanup.remove(inRead);
                    cleanup.remove(outWrite);
                }
                if (ok == 0) throw fail("CreateProcessW (in the AppContainer)", createError);
                process = pi.get(ADDRESS, 0);
                MemorySegment thread = pi.get(ADDRESS, 8);
                long pid = Integer.toUnsignedLong(pi.get(JAVA_INT, 16));
                try {

                    check(st, "AssignProcessToJobObject", (int) AssignProcessToJobObject.invoke(st, job, process));
                    MemorySegment in = a.allocate(JAVA_INT);
                    check(st, "IsProcessInJob", (int) IsProcessInJob.invoke(st, process, job, in));
                    if (in.get(JAVA_INT, 0) == 0) throw new WinError("The process isn't in its job after assigning it", 0);
                    verifyToken(a, st, process, sidString(a, st, sid), wanted);
                    int prev = (int) ResumeThread.invoke(st, thread);
                    if (prev == -1) throw fail("ResumeThread", lastError(st));
                } finally {
                    closeQuietly(thread);
                }
                String enforced = "AppContainer " + spec.sandboxName() + " (files: only its granted folders, plus listing names in their parent folders; network: "
                        + (spec.network() ? "outbound internet" : "none") + "; registry: its own) + Job Object (memory "
                        + spec.limits().memoryMb() + " MB hard, CPU " + spec.limits().cpuPercent() + "% hard cap, max "
                        + spec.limits().maxProcesses() + " processes, no breakaway, kill on close) on its own desktop";
                WinProc proc = new WinProc(job, process, outRead, inWrite, pid, enforced);
                proc.watchMainExit();
                started = true; // from here the WinProc owns the job, the process and the pipes
                return proc;
            } finally {
                DeleteProcThreadAttributeList.invoke(st, attrs);
                for (MemorySegment c : capSids) {
                    MemorySegment ignored2 = (MemorySegment) LocalFree.invoke(st, c);
                }
            }
        } finally {
            if (!started) {
                if (!isNull(process)) {
                    int ignored = (int) TerminateJobObject.invoke(st, job, 1);
                    int killed = (int) TerminateProcess.invoke(st, process, 1);
                    int waited = (int) WaitForSingleObject.invoke(st, process, 5000);
                    if (killed == 0 && waited != WAIT_OBJECT_0) {
                        System.err.println("[vcc-workbench] WARNING: a sandbox process that never ran could not be ended.");
                    }
                    closeQuietly(process);
                }
                for (MemorySegment h : cleanup) closeQuietly(h); // closing the job ends anything in it
            }
        }
    }

    /**
     * Before the process runs a single instruction: its token must be an AppContainer token for exactly this
     * sandbox, with exactly the capabilities asked for. Anything else and nothing starts.
     */
    private static void verifyToken(Arena a, MemorySegment st, MemorySegment process, String expectedSid, List<String> wantedCaps) throws Throwable {
        MemorySegment ph = a.allocate(ADDRESS);
        check(st, "OpenProcessToken", (int) OpenProcessToken.invoke(st, process, TOKEN_QUERY, ph));
        MemorySegment token = ph.get(ADDRESS, 0);
        try {
            MemorySegment isAc = a.allocate(JAVA_INT);
            MemorySegment len = a.allocate(JAVA_INT);
            check(st, "GetTokenInformation(IsAppContainer)", (int) GetTokenInformation.invoke(st, token, TokenIsAppContainer, isAc, 4, len));
            if (isAc.get(JAVA_INT, 0) == 0) throw new WinError("The process token isn't an AppContainer token", 0);
            MemorySegment buf = a.allocate(4096, 8);
            check(st, "GetTokenInformation(AppContainerSid)", (int) GetTokenInformation.invoke(st, token, TokenAppContainerSid, buf, 4096, len));
            String got = sidString(a, st, buf.get(ADDRESS, 0));
            if (!got.equalsIgnoreCase(expectedSid)) throw new WinError("The process runs in the wrong AppContainer (" + got + ")", 0);
            MemorySegment caps = a.allocate(16384, 8);
            check(st, "GetTokenInformation(Capabilities)", (int) GetTokenInformation.invoke(st, token, TokenCapabilities, caps, 16384, len));
            int n = caps.get(JAVA_INT, 0);
            java.util.Set<String> have = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (int i = 0; i < n; i++) have.add(sidString(a, st, caps.get(ADDRESS, 8 + SID_AND_ATTRIBUTES_SIZE * i)));
            java.util.Set<String> want = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            want.addAll(wantedCaps);
            if (!have.equals(want)) throw new WinError("The process has capabilities " + have + ", expected " + want, 0);
        } finally {
            closeQuietly(token);
        }
    }

    /** Sets the job's limits, then reads them back: if Windows didn't take them exactly, nothing starts. */
    static void applyLimits(Arena a, MemorySegment st, MemorySegment job, Limits l) throws Throwable {
        int flags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE | JOB_OBJECT_LIMIT_JOB_MEMORY | JOB_OBJECT_LIMIT_ACTIVE_PROCESS
                | JOB_OBJECT_LIMIT_DIE_ON_UNHANDLED_EXCEPTION; // no BREAKAWAY_OK, no SILENT_BREAKAWAY_OK
        long memory = l.memoryMb() * 1024L * 1024L;
        MemorySegment ext = a.allocate(EXT_LIMIT_SIZE, 8);
        ext.set(JAVA_INT, EXT_LIMIT_FLAGS, flags);
        ext.set(JAVA_INT, EXT_ACTIVE_PROCESS_LIMIT, l.maxProcesses());
        ext.set(JAVA_LONG, EXT_JOB_MEMORY_LIMIT, memory);
        check(st, "SetInformationJobObject(limits)", (int) SetInformationJobObject.invoke(st, job, JobObjectExtendedLimitInformation, ext, (int) EXT_LIMIT_SIZE));
        MemorySegment cpu = a.allocate(8, 8);
        cpu.set(JAVA_INT, 0, JOB_OBJECT_CPU_RATE_CONTROL_ENABLE | JOB_OBJECT_CPU_RATE_CONTROL_HARD_CAP);
        cpu.set(JAVA_INT, 4, l.cpuPercent() * 100);
        check(st, "SetInformationJobObject(CPU)", (int) SetInformationJobObject.invoke(st, job, JobObjectCpuRateControlInformation, cpu, 8));
        MemorySegment ui = a.allocate(4, 4);
        ui.set(JAVA_INT, 0, JOB_OBJECT_UILIMIT_ALL);
        check(st, "SetInformationJobObject(UI)", (int) SetInformationJobObject.invoke(st, job, JobObjectBasicUIRestrictions, ui, 4));

        MemorySegment back = a.allocate(EXT_LIMIT_SIZE, 8);
        check(st, "QueryInformationJobObject(limits)", (int) QueryInformationJobObject.invoke(st, job, JobObjectExtendedLimitInformation, back, (int) EXT_LIMIT_SIZE, MemorySegment.NULL));
        int gotFlags = back.get(JAVA_INT, EXT_LIMIT_FLAGS);
        if ((gotFlags & flags) != flags || (gotFlags & (JOB_OBJECT_LIMIT_BREAKAWAY_OK | JOB_OBJECT_LIMIT_SILENT_BREAKAWAY_OK)) != 0
                || back.get(JAVA_LONG, EXT_JOB_MEMORY_LIMIT) != memory || back.get(JAVA_INT, EXT_ACTIVE_PROCESS_LIMIT) != l.maxProcesses()) {
            throw new WinError("Windows didn't apply the job limits as set (flags 0x" + Integer.toHexString(gotFlags) + ")", 0);
        }
        MemorySegment cpuBack = a.allocate(8, 8);
        check(st, "QueryInformationJobObject(CPU)", (int) QueryInformationJobObject.invoke(st, job, JobObjectCpuRateControlInformation, cpuBack, 8, MemorySegment.NULL));
        if ((cpuBack.get(JAVA_INT, 0) & JOB_OBJECT_CPU_RATE_CONTROL_HARD_CAP) == 0 || cpuBack.get(JAVA_INT, 4) != l.cpuPercent() * 100) {
            throw new WinError("Windows didn't apply the CPU cap as set", 0);
        }
        MemorySegment uiBack = a.allocate(4, 4);
        check(st, "QueryInformationJobObject(UI)", (int) QueryInformationJobObject.invoke(st, job, JobObjectBasicUIRestrictions, uiBack, 4, MemorySegment.NULL));
        if ((uiBack.get(JAVA_INT, 0) & JOB_OBJECT_UILIMIT_ALL) != JOB_OBJECT_UILIMIT_ALL) throw new WinError("Windows didn't apply the UI restrictions as set", 0);
    }

    private static void check(MemorySegment st, String call, int ok) throws WinError {
        if (ok == 0) throw fail(call, lastError(st));
    }
}
