package dev.valeria.vcc.workbench.win;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

/**
 * The few Win32 calls the sandbox needs, through Java's Foreign Function and Memory API (Java 22+).
 * Every handle-returning call records GetLastError so failures can be reported exactly. x64 only.
 */
final class Win32 {
    private Win32() {}

    private static final Linker LINKER = Linker.nativeLinker();
    private static final Arena LIBS = Arena.global();
    private static final SymbolLookup KERNEL32 = SymbolLookup.libraryLookup("kernel32", LIBS);
    private static final SymbolLookup ADVAPI32 = SymbolLookup.libraryLookup("advapi32", LIBS);
    private static final SymbolLookup USERENV = SymbolLookup.libraryLookup("userenv", LIBS);
    private static final SymbolLookup KERNELBASE = SymbolLookup.libraryLookup("kernelbase", LIBS);
    private static final SymbolLookup USER32 = SymbolLookup.libraryLookup("user32", LIBS);
    private static final SymbolLookup OLE32 = SymbolLookup.libraryLookup("ole32", LIBS);

    static final StructLayout CAPTURE = Linker.Option.captureStateLayout();
    private static final VarHandle LAST_ERROR = CAPTURE.varHandle(MemoryLayout.PathElement.groupElement("GetLastError"));

    // ---- constants ----
    static final int CREATE_SUSPENDED = 0x00000004;
    static final int CREATE_UNICODE_ENVIRONMENT = 0x00000400;
    static final int EXTENDED_STARTUPINFO_PRESENT = 0x00080000;
    static final int CREATE_NO_WINDOW = 0x08000000;
    static final int CREATE_BREAKAWAY_FROM_JOB = 0x01000000;
    static final int STARTF_USESTDHANDLES = 0x00000100;
    static final int HANDLE_FLAG_INHERIT = 0x1;
    static final long PROC_THREAD_ATTRIBUTE_HANDLE_LIST = 0x20002L;
    static final long PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES = 0x20009L;
    static final int SE_GROUP_ENABLED = 0x4;
    static final int WAIT_OBJECT_0 = 0;
    static final int WAIT_TIMEOUT = 0x102;
    static final int STILL_ACTIVE = 259;
    static final int ERROR_BROKEN_PIPE = 109;
    static final int ERROR_ACCESS_DENIED = 5;
    static final int HRESULT_ALREADY_EXISTS = 0x800700B7;

    // Job object information classes and flags
    static final int JobObjectBasicAccountingInformation = 1;
    static final int JobObjectBasicUIRestrictions = 4;
    static final int JobObjectExtendedLimitInformation = 9;
    static final int JobObjectCpuRateControlInformation = 15;
    static final int JOB_OBJECT_LIMIT_ACTIVE_PROCESS = 0x00000008;
    static final int JOB_OBJECT_LIMIT_JOB_MEMORY = 0x00000200;
    static final int JOB_OBJECT_LIMIT_DIE_ON_UNHANDLED_EXCEPTION = 0x00000400;
    static final int JOB_OBJECT_LIMIT_BREAKAWAY_OK = 0x00000800;
    static final int JOB_OBJECT_LIMIT_SILENT_BREAKAWAY_OK = 0x00001000;
    static final int JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE = 0x00002000;
    static final int JOB_OBJECT_CPU_RATE_CONTROL_ENABLE = 0x1;
    static final int JOB_OBJECT_CPU_RATE_CONTROL_HARD_CAP = 0x4;
    static final int JOB_OBJECT_UILIMIT_ALL = 0xFF;

    static final int TOKEN_QUERY = 0x0008;
    static final int TokenElevation = 20, TokenIsAppContainer = 29, TokenCapabilities = 30, TokenAppContainerSid = 31;

    // ---- struct sizes and offsets (x64) ----
    static final long SECURITY_ATTRIBUTES_SIZE = 24;     // nLength@0, lpSecurityDescriptor@8, bInheritHandle@16
    static final long STARTUPINFOEXW_SIZE = 112;         // STARTUPINFOW (104) + lpAttributeList@104
    static final long SI_FLAGS = 60, SI_STDIN = 80, SI_STDOUT = 88, SI_STDERR = 96, SI_ATTRLIST = 104;
    static final long PROCESS_INFORMATION_SIZE = 24;     // hProcess@0, hThread@8, dwProcessId@16, dwThreadId@20
    static final long SECURITY_CAPABILITIES_SIZE = 24;   // AppContainerSid@0, Capabilities@8, CapabilityCount@16, Reserved@20
    static final long SID_AND_ATTRIBUTES_SIZE = 16;      // Sid@0, Attributes@8
    static final long EXT_LIMIT_SIZE = 144;              // see JOBOBJECT_EXTENDED_LIMIT_INFORMATION
    static final long EXT_LIMIT_FLAGS = 16, EXT_ACTIVE_PROCESS_LIMIT = 40, EXT_JOB_MEMORY_LIMIT = 120, EXT_PEAK_JOB_MEMORY = 136;
    static final long ACCOUNTING_SIZE = 48;              // TotalUserTime@0, TotalKernelTime@8, TotalProcesses@36, ActiveProcesses@40

    // ---- functions ----
    private static MethodHandle k32(String name, FunctionDescriptor fd) {
        return LINKER.downcallHandle(KERNEL32.find(name).orElseThrow(), fd, Linker.Option.captureCallState("GetLastError"));
    }

    private static MethodHandle adv(String name, FunctionDescriptor fd) {
        return LINKER.downcallHandle(ADVAPI32.find(name).orElseThrow(), fd, Linker.Option.captureCallState("GetLastError"));
    }

    private static MethodHandle env(String name, FunctionDescriptor fd) {
        return LINKER.downcallHandle(USERENV.find(name).orElseThrow(), fd);
    }

    static final MethodHandle CreateJobObjectW = k32("CreateJobObjectW", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle SetInformationJobObject = k32("SetInformationJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
    static final MethodHandle QueryInformationJobObject = k32("QueryInformationJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    static final MethodHandle AssignProcessToJobObject = k32("AssignProcessToJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle IsProcessInJob = k32("IsProcessInJob", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle TerminateJobObject = k32("TerminateJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    static final MethodHandle TerminateProcess = k32("TerminateProcess", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    static final MethodHandle CloseHandle = k32("CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    static final MethodHandle CreatePipe = k32("CreatePipe", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
    static final MethodHandle SetHandleInformation = k32("SetHandleInformation", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT));
    static final MethodHandle InitializeProcThreadAttributeList = k32("InitializeProcThreadAttributeList", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
    static final MethodHandle UpdateProcThreadAttribute = k32("UpdateProcThreadAttribute", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS));
    static final MethodHandle DeleteProcThreadAttributeList = k32("DeleteProcThreadAttributeList", FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle CreateProcessW = k32("CreateProcessW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle ResumeThread = k32("ResumeThread", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    static final MethodHandle WaitForSingleObject = k32("WaitForSingleObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    static final MethodHandle GetExitCodeProcess = k32("GetExitCodeProcess", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle ReadFile = k32("ReadFile", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle WriteFile = k32("WriteFile", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle LocalFree = k32("LocalFree", FunctionDescriptor.of(ADDRESS, ADDRESS));
    static final MethodHandle CreateDesktopW = LINKER.downcallHandle(USER32.find("CreateDesktopW").orElseThrow(),
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS), Linker.Option.captureCallState("GetLastError"));
    static final MethodHandle ConvertStringSecurityDescriptorToSecurityDescriptorW = adv("ConvertStringSecurityDescriptorToSecurityDescriptorW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    /** FOLDERID_ProgramFiles, from Windows (not the environment). */
    static java.nio.file.Path programFiles() throws Throwable {
        MethodHandle get = LINKER.downcallHandle(SymbolLookup.libraryLookup("shell32", LIBS).find("SHGetKnownFolderPath").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
        try (Arena a = Arena.ofConfined()) {
            MemorySegment id = a.allocate(16, 4); // {905e63b6-c1bf-494e-b29c-65b732d3d21a}
            id.set(JAVA_INT, 0, 0x905e63b6);
            id.set(java.lang.foreign.ValueLayout.JAVA_SHORT, 4, (short) 0xc1bf);
            id.set(java.lang.foreign.ValueLayout.JAVA_SHORT, 6, (short) 0x494e);
            byte[] rest = {(byte) 0xb2, (byte) 0x9c, 0x65, (byte) 0xb7, 0x32, (byte) 0xd3, (byte) 0xd2, 0x1a};
            MemorySegment.copy(rest, 0, id, java.lang.foreign.ValueLayout.JAVA_BYTE, 8, 8);
            MemorySegment out = a.allocate(ADDRESS);
            int hr = (int) get.invoke(id, 0, MemorySegment.NULL, out);
            MemorySegment p = out.get(ADDRESS, 0);
            try {
                if (hr != 0) throw new WinError("SHGetKnownFolderPath failed", hr);
                return java.nio.file.Path.of(readWstr(p));
            } finally {
                CoTaskMemFree.invoke(p);
            }
        }
    }

    /** Whether this process runs as administrator, from its own token (no other program is started to find out). */
    static boolean elevated() throws Throwable {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment st = a.allocate(CAPTURE);
            MemorySegment ph = a.allocate(ADDRESS), out = a.allocate(JAVA_INT), len = a.allocate(JAVA_INT);
            MemorySegment self = MemorySegment.ofAddress(-1L); // GetCurrentProcess()
            if ((int) OpenProcessToken.invoke(st, self, TOKEN_QUERY, ph) == 0) throw new WinError("OpenProcessToken failed", lastError(st));
            MemorySegment token = ph.get(ADDRESS, 0);
            try {
                if ((int) GetTokenInformation.invoke(st, token, TokenElevation, out, 4, len) == 0) throw new WinError("GetTokenInformation(TokenElevation) failed", lastError(st));
                return out.get(JAVA_INT, 0) != 0;
            } finally {
                closeQuietly(token);
            }
        }
    }

    static final MethodHandle GetFinalPathNameByHandleW = k32("GetFinalPathNameByHandleW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT));
    static final MethodHandle GetFileInformationByHandle = k32("GetFileInformationByHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final int FILE_FLAG_OPEN_REPARSE_POINT = 0x00200000, FILE_ATTRIBUTE_DIRECTORY = 0x10, FILE_ATTRIBUTE_REPARSE_POINT = 0x400;
    static final long BY_HANDLE_FILE_INFORMATION_SIZE = 52; // dwFileAttributes@0
    static final MethodHandle CreateFileW = k32("CreateFileW", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
    static final MethodHandle GetSecurityInfo = LINKER.downcallHandle(ADVAPI32.find("GetSecurityInfo").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
    static final MethodHandle ConvertSecurityDescriptorToStringSecurityDescriptorW = adv("ConvertSecurityDescriptorToStringSecurityDescriptorW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle SetSecurityDescriptorControl = adv("SetSecurityDescriptorControl", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_SHORT, JAVA_SHORT));
    static final short SE_DACL_AUTO_INHERIT_REQ = 0x0100, SE_DACL_AUTO_INHERITED = 0x0400, SE_DACL_PROTECTED = 0x1000;
    static final int PROTECTED_DACL_SECURITY_INFORMATION = 0x80000000, UNPROTECTED_DACL_SECURITY_INFORMATION = 0x20000000;
    static final MethodHandle SetKernelObjectSecurity = adv("SetKernelObjectSecurity", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    static final int READ_CONTROL = 0x00020000, WRITE_DAC = 0x00040000, FILE_SHARE_ALL = 0x7, OPEN_EXISTING = 3,
            FILE_FLAG_BACKUP_SEMANTICS = 0x02000000, SE_FILE_OBJECT = 1, DACL_SECURITY_INFORMATION = 0x4, OWNER_SECURITY_INFORMATION = 0x1;
    static final MethodHandle DefineDosDeviceW = k32("DefineDosDeviceW", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle QueryDosDeviceW = k32("QueryDosDeviceW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
    static final MethodHandle OpenProcessToken = adv("OpenProcessToken", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    static final MethodHandle GetTokenInformation = adv("GetTokenInformation", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    static final MethodHandle ConvertStringSidToSidW = adv("ConvertStringSidToSidW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle ConvertSidToStringSidW = adv("ConvertSidToStringSidW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle FreeSid = LINKER.downcallHandle(ADVAPI32.find("FreeSid").orElseThrow(), FunctionDescriptor.of(ADDRESS, ADDRESS));
    static final MethodHandle DeriveCapabilitySidsFromName = LINKER.downcallHandle(KERNELBASE.find("DeriveCapabilitySidsFromName").orElseThrow(),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS), Linker.Option.captureCallState("GetLastError"));
    static final MethodHandle DeleteAppContainerProfile = env("DeleteAppContainerProfile", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    static final MethodHandle GetAppContainerFolderPath = env("GetAppContainerFolderPath", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    static final MethodHandle CoTaskMemFree = LINKER.downcallHandle(OLE32.find("CoTaskMemFree").orElseThrow(), FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle CreateAppContainerProfile = env("CreateAppContainerProfile", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
    static final MethodHandle DeriveAppContainerSidFromAppContainerName = env("DeriveAppContainerSidFromAppContainerName", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));

    // ---- helpers ----

    /** A NUL-terminated UTF-16 string in {@code a}. */
    static MemorySegment wstr(Arena a, String s) {
        byte[] b = (s + "\0").getBytes(StandardCharsets.UTF_16LE);
        MemorySegment m = a.allocate(b.length, 8);
        MemorySegment.copy(b, 0, m, ValueLayout.JAVA_BYTE, 0, b.length);
        return m;
    }

    /** Reads a NUL-terminated UTF-16 string at {@code p}. */
    static String readWstr(MemorySegment p) {
        return p.reinterpret(Integer.MAX_VALUE).getString(0, StandardCharsets.UTF_16LE);
    }

    static int lastError(MemorySegment state) {
        return (int) LAST_ERROR.get(state, 0L);
    }

    static boolean isNull(MemorySegment p) {
        return p == null || p.address() == 0;
    }

    /** Wraps a failed Win32 call in an exception naming it and its error code. */
    static WinError fail(String call, int error) {
        return new WinError(call + " failed (Windows error " + error + describe(error) + ")", error);
    }

    private static String describe(int e) {
        return switch (e) {
            case 2 -> ": file not found";
            case 3 -> ": path not found";
            case 5 -> ": access denied";
            case 6 -> ": invalid handle";
            case 87 -> ": invalid parameter";
            case 1450 -> ": insufficient system resources";
            default -> "";
        };
    }

    static void closeQuietly(MemorySegment h) {
        if (isNull(h)) return;
        try (Arena a = Arena.ofConfined()) {
            int ignored = (int) CloseHandle.invoke(a.allocate(CAPTURE), h);
        } catch (Throwable ignored) {
            // nothing more to do
        }
    }

    /** A Win32 failure with its error code. */
    static final class WinError extends Exception {
        final int code;

        WinError(String message, int code) {
            super(message);
            this.code = code;
        }
    }
}
