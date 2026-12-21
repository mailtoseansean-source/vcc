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
    /** Tests only: extra capability SIDs to add (for example to try loopback rules). */
    List<String> extraCapabilities = List.of();
    private String parentListSid;
    private final Grants grants;
    private final String systemRoot;

    public WinSandboxLauncher(Path grantsFile) throws IOException {
        String root = System.getenv("SystemRoot");
        this.systemRoot = root == null ? "C:\\Windows" : root;
        this.grants = new Grants(grantsFile, systemRoot);
    }

    @Override public String describe() {
        return "Windows AppContainer + Job Object (enforced by Windows: only granted folders, network only when allowed, hard memory/CPU/process limits, no breakaway, kill on close)";
    }

    @Override public String selfTest(Path workspace) throws Exception {
        return new SelfTest(this, workspace).run();
    }

    @Override public Proc launch(LaunchSpec spec) throws WorkbenchException, IOException {
        spec.check();
        String cmdline = WinCommandLine.build(spec.command(), systemRoot);
        Map<String, String> env = SandboxEnv.build(System.getenv(), spec.home(), spec.tmp(), spec.env());
        // Windows points an AppContainer's temp folder at %LOCALAPPDATA%\\Packages\\<name>\\AC\\Temp. LOCALAPPDATA is inside
        // the sandbox's own home, so make that folder exist (Java and Gradle refuse to start without it).
        java.nio.file.Files.createDirectories(Path.of(env.get("LOCALAPPDATA"), "Packages", spec.sandboxName(), "AC", "Temp"));
        String block = SandboxEnv.block(env);
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment sid = containerSid(a, spec.sandboxName());
            try {
                String sidString = sidString(a, st, sid);
                for (Path p : spec.readWrite()) grants.ensure(sidString, p, true);
                for (Path p : spec.readOnly()) grants.ensure(sidString, p, false);
                String capSid = parentListSid();
                for (Path p : spec.readWrite()) grants.ensureParents(capSid, p);
                for (Path p : spec.readOnly()) grants.ensureParents(capSid, p);
                return start(a, st, sid, spec, cmdline, block);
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

    /** SID string of the shared parent-listing capability. */
    public synchronized String parentListSid() throws Throwable {
        if (parentListSid != null) return parentListSid;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment groups = a.allocate(ADDRESS), groupCount = a.allocate(JAVA_INT), caps = a.allocate(ADDRESS), capCount = a.allocate(JAVA_INT);
            check(st, "DeriveCapabilitySidsFromName", (int) DeriveCapabilitySidsFromName.invoke(st, wstr(a, PARENT_LIST_CAPABILITY), groups, groupCount, caps, capCount));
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

            MemorySegment sa = a.allocate(SECURITY_ATTRIBUTES_SIZE, 8);
            sa.set(JAVA_INT, 0, (int) SECURITY_ATTRIBUTES_SIZE);
            sa.set(JAVA_INT, 16, 1); // inheritable; only the child's ends are put in its handle list
            MemorySegment r = a.allocate(ADDRESS), w = a.allocate(ADDRESS);
            check(st, "CreatePipe", (int) CreatePipe.invoke(st, r, w, sa, 0));
            MemorySegment outRead = r.get(ADDRESS, 0), outWrite = w.get(ADDRESS, 0);
            cleanup.add(outRead);
            cleanup.add(outWrite);
            check(st, "SetHandleInformation", (int) SetHandleInformation.invoke(st, outRead, HANDLE_FLAG_INHERIT, 0));
            check(st, "CreatePipe", (int) CreatePipe.invoke(st, r, w, sa, 0));
            MemorySegment inRead = r.get(ADDRESS, 0), inWrite = w.get(ADDRESS, 0);
            cleanup.add(inRead);
            cleanup.add(inWrite);
            check(st, "SetHandleInformation", (int) SetHandleInformation.invoke(st, inWrite, HANDLE_FLAG_INHERIT, 0));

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
                si.set(ADDRESS, SI_STDIN, inRead);
                si.set(ADDRESS, SI_STDOUT, outWrite);
                si.set(ADDRESS, SI_STDERR, outWrite);
                si.set(ADDRESS, SI_ATTRLIST, attrs);
                MemorySegment pi = a.allocate(PROCESS_INFORMATION_SIZE, 8);
                int flags = CREATE_SUSPENDED | EXTENDED_STARTUPINFO_PRESENT | CREATE_UNICODE_ENVIRONMENT | CREATE_NO_WINDOW;
                int ok = (int) CreateProcessW.invoke(st, MemorySegment.NULL, wstr(a, cmdline), MemorySegment.NULL, MemorySegment.NULL,
                        1, flags, wstr(a, envBlock), wstr(a, spec.dir().toString()), si, pi);
                if (ok == 0) throw fail("CreateProcessW (in the AppContainer)", lastError(st));
                process = pi.get(ADDRESS, 0);
                MemorySegment thread = pi.get(ADDRESS, 8);
                long pid = Integer.toUnsignedLong(pi.get(JAVA_INT, 16));
                try {
                    // The child has its own copies now.
                    closeQuietly(inRead);
                    closeQuietly(outWrite);
                    cleanup.remove(inRead);
                    cleanup.remove(outWrite);

                    check(st, "AssignProcessToJobObject", (int) AssignProcessToJobObject.invoke(st, job, process));
                    MemorySegment in = a.allocate(JAVA_INT);
                    check(st, "IsProcessInJob", (int) IsProcessInJob.invoke(st, process, job, in));
                    if (in.get(JAVA_INT, 0) == 0) throw new WinError("The process isn't in its job after assigning it", 0);
                    int prev = (int) ResumeThread.invoke(st, thread);
                    if (prev == -1) throw fail("ResumeThread", lastError(st));
                } finally {
                    closeQuietly(thread);
                }
                started = true;
                String enforced = "AppContainer " + spec.sandboxName() + " (files: only its granted folders, plus listing names in their parent folders; network: "
                        + (spec.network() ? "outbound internet" : "none") + "; registry: its own) + Job Object (memory "
                        + spec.limits().memoryMb() + " MB hard, CPU " + spec.limits().cpuPercent() + "% hard cap, max "
                        + spec.limits().maxProcesses() + " processes, no breakaway, kill on close)";
                WinProc proc = new WinProc(job, process, outRead, inWrite, pid, enforced);
                proc.watchMainExit();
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
                    int ignored = (int) TerminateProcess.invoke(st, process, 1);
                    closeQuietly(process);
                }
                for (MemorySegment h : cleanup) closeQuietly(h); // closing the job ends anything in it
            }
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
    }

    private static void check(MemorySegment st, String call, int ok) throws WinError {
        if (ok == 0) throw fail(call, lastError(st));
    }
}
