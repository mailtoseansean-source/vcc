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
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--root" -> root = args[++i];
                case "--java21" -> java = Optional.of(Path.of(args[++i]));
                case "--allow-any-parent" -> anyParent = true;
                default -> fail("Unknown option " + args[i]);
            }
        }
        if (root == null) fail("Missing --root <VCC folder>");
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
        JobRunner runner = new JobRunner(logs, stop, log);
        Runtime.getRuntime().addShutdownHook(new Thread(runner::close));
        Optional<Path> javaOverride = java;
        Optional<Path> java21 = JavaLocator.find21(javaOverride, JavaLocator.DEFAULT_SEARCH);
        ToolRegistry registry = new ToolRegistry();
        new WorkbenchTools(ws, stop, runner, log, new ApprovalStore(approvalsFile()), new WindowApprovals(approvalsFile().getParent().resolve("asks"), Duration.ofSeconds(ApprovalWindow.TIMEOUT_SECONDS + 10), WindowApprovals.defaultLauncher()),
                () -> java21, clock, Duration.ofSeconds(50)).register(registry);
        log.event("start", new com.google.gson.JsonObject());
        System.err.println("[vcc-workbench] workspace " + ws.root() + ", Java 21 " + java21.map(Path::toString).orElse("NOT FOUND"));
        McpProtocol protocol = new McpProtocol(registry, Optional::empty, "vcc-workbench", version(),
                "Local build helper for Sean's VCC workspace. Only listed jobs; changed build scripts need Sean's Allow. Not sandboxed.");
        StdioServer.run(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)), out, protocol);
        runner.close();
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
