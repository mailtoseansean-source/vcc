package dev.valeria.vcc.workbench;

import dev.valeria.vcc.core.mcp.McpProtocol;
import dev.valeria.vcc.core.tools.ToolRegistry;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * Started by the Claude app: {@code java -jar vcc-workbench.jar --root C:\Users\mailt\VCC [--java21 <home>]}.
 * Talks MCP over stdin/stdout only. Logs to stderr and VCC\logs.
 */
public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
        String root = null;
        Optional<Path> java = Optional.empty();
        boolean anyParent = false;
        boolean unsandboxed = false;
        String parentList = null;
        String expectSha = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--root" -> root = args[++i];
                case "--java21" -> java = Optional.of(Path.of(args[++i]));
                case "--allow-any-parent" -> anyParent = true;
                case "--allow-unsandboxed" -> unsandboxed = true;
                case "--parent-list" -> parentList = args[++i];
                case "--revoke-sandbox-grants" -> parentList = "revoke-all";
                case "--expect-sha256" -> expectSha = args[++i];
                default -> fail("Unknown option " + args[i]);
            }
        }
        if (root == null) fail("Missing --root <VCC folder>");
        if (parentList != null) {
            // A command Sean runs himself (grant needs an administrator terminal); not the MCP server.
            try {
                Object report = Class.forName("dev.valeria.vcc.workbench.win.ParentListSetup").getMethod("run", String.class, Path.class, Path.class, boolean.class, String.class)
                        .invoke(null, parentList, Path.of(root), approvalsFile().getParent().resolve("grants.txt"), StartupChecks.currentProcessElevated(), expectSha);
                out.println(report);
                System.exit(0);
            } catch (java.lang.reflect.InvocationTargetException e) {
                fail(String.valueOf(e.getCause().getMessage()));
            }
        }
        Optional<String> refuse = StartupChecks.refuseReason(StartupChecks.currentProcessElevated(),
                StartupChecks.hasClaudeAncestor(StartupChecks.ancestorCommands(6)), anyParent);
        if (refuse.isPresent()) fail(refuse.get());
        StartupChecks.rootProblem(Path.of(root)).ifPresent(Main::fail);

        Workspace ws = new Workspace(Path.of(root));
        ws.init();
        Path logs = ws.root().resolve("logs");
        Clock clock = Clock.systemDefaultZone();
        WorkbenchLog log = new WorkbenchLog(logs, clock);
        StopSwitch stop = new StopSwitch(ws.root());
        dev.valeria.vcc.workbench.sandbox.Launcher launcher = chooseLauncher(unsandboxed, ws.root());
        launcher.cleanupStale(ws.root()); // profiles a crashed helper left behind
        JobRunner runner = new JobRunner(logs, stop, log, JobRunner.DEFAULT_MAX_LOG_BYTES, launcher);
        Settings settings = Settings.load(ws.root());
        runner.minFreeBytes(settings.minFreeBytes());
        Backups backups = new Backups(ws.root(), settings, clock, runner::freeBytes);
        try {
            backups.recover(); // undoes a restore the PC or Claude died in the middle of
        } catch (java.io.IOException e) {
            System.err.println("[vcc-workbench] an unfinished restore couldn't be undone yet: " + e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(runner::close));
        Optional<Path> javaOverride = java;
        Optional<Path> java21 = JavaLocator.find21(javaOverride, JavaLocator.DEFAULT_SEARCH);
        ToolRegistry registry = new ToolRegistry();
        WorkbenchTools tools = new WorkbenchTools(ws, stop, runner, log, new ApprovalStore(approvalsFile()), new WindowApprovals(approvalsFile().getParent().resolve("asks"), Duration.ofSeconds(ApprovalWindow.TIMEOUT_SECONDS + 10), WindowApprovals.defaultLauncher()),
                () -> java21, clock, Duration.ofSeconds(50), backups);
        tools.register(registry);
        com.google.gson.JsonObject started = new com.google.gson.JsonObject();
        started.addProperty("version", version());
        started.addProperty("java", Runtime.version().toString());
        started.addProperty("isolation", launcher.describe());
        log.event("start", started);
        relayRuntime(tools, ws);
        System.err.println("[vcc-workbench] workspace " + ws.root() + ", Java 21 " + java21.map(Path::toString).orElse("NOT FOUND"));
        McpProtocol protocol = new McpProtocol(registry, Optional::empty, "vcc-workbench", version(),
                "Local build helper for Sean's VCC workspace. Only listed jobs; changed build scripts need Sean's Allow. Jobs run in a Windows sandbox; workbench_status says what is enforced.");
        StdioServer.run(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)), out, protocol);
        runner.close();
    }

    /**
     * Windows: the AppContainer + Job Object launcher, or a launcher that refuses everything if it can't load.
     * Elsewhere: refuse, unless --allow-unsandboxed (development only).
     */
    static dev.valeria.vcc.workbench.sandbox.Launcher chooseLauncher(boolean unsandboxed, Path workspace) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows");
        if (!windows) {
            return unsandboxed ? new dev.valeria.vcc.workbench.sandbox.PlainLauncher()
                    : new dev.valeria.vcc.workbench.sandbox.RefusingLauncher("not Windows; start with --allow-unsandboxed for development only");
        }
        if (Runtime.version().feature() < 22) {
            return new dev.valeria.vcc.workbench.sandbox.RefusingLauncher("the helper must run on Java 22 or newer (Java 25 recommended); it is on " + Runtime.version());
        }
        try {
            Path grants = approvalsFile().getParent().resolve("grants.txt");
            return (dev.valeria.vcc.workbench.sandbox.Launcher) Class.forName("dev.valeria.vcc.workbench.win.WinSandboxLauncher")
                    .getConstructor(Path.class, Path.class).newInstance(grants, workspace);
        } catch (ReflectiveOperationException | LinkageError e) {
            Throwable cause = e instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : e;
            return new dev.valeria.vcc.workbench.sandbox.RefusingLauncher("couldn't load the Windows sandbox: " + cause);
        }
    }

    /**
     * The relay half that runs inside a server's sandbox needs this helper's classes. It gets a copy in
     * VCC\sandboxes\shared\bin, never read access to ~/.vcc where the helper and its approvals live.
     */
    static void relayRuntime(WorkbenchTools tools, Workspace ws) {
        try {
            Path jar = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!java.nio.file.Files.isRegularFile(jar)) return; // running from classes (tests): no relay
            Path bin = java.nio.file.Files.createDirectories(ws.root().resolve("sandboxes").resolve("shared").resolve("bin"));
            Path copy = bin.resolve("vcc-workbench.jar");
            java.nio.file.Files.copy(jar, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            tools.relayRuntime(Path.of(System.getProperty("java.home")), copy);
        } catch (Exception e) {
            System.err.println("[vcc-workbench] joining test servers won't work this session: " + e);
        }
    }

    /** Kept outside the workspace so a build can't approve its own changes by editing a file next to it. */
    static Path approvalsFile() {
        return Path.of(System.getProperty("user.home"), ".vcc", "workbench", "approvals.json");
    }

    private static String version() {
        String v = Main.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }

    private static void fail(String message) {
        System.err.println("[vcc-workbench] " + message);
        System.exit(2);
    }
}
