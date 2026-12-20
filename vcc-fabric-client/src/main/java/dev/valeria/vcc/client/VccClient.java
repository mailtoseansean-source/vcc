package dev.valeria.vcc.client;

import dev.valeria.vcc.client.edit.EditEngine;
import dev.valeria.vcc.client.tools.BuildTools;
import dev.valeria.vcc.client.tools.HeightmapTool;
import dev.valeria.vcc.client.tools.PlayerTool;
import dev.valeria.vcc.client.tools.ReadBlocksTool;
import dev.valeria.vcc.client.tools.RecentMessagesTool;
import dev.valeria.vcc.client.tools.RunCommandTool;
import dev.valeria.vcc.client.tools.ScreenshotTool;
import dev.valeria.vcc.client.tools.StatusTool;
import dev.valeria.vcc.core.auth.TokenStore;
import dev.valeria.vcc.core.bridge.BridgeConfig;
import dev.valeria.vcc.core.http.McpHttpServer;
import dev.valeria.vcc.core.http.PortPicker;
import dev.valeria.vcc.core.mcp.McpProtocol;
import dev.valeria.vcc.core.safety.FeedbackCollector;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolRegistry;
import dev.valeria.vcc.core.tools.ToolResult;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public final class VccClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("vcc");
    static final String INSTRUCTIONS = "Tools for Sean's Minecraft 1.21.11 game (Valeria Combat Championships development). "
            + "Call vcc_status first. Coordinates: x east, y up, z south. read_blocks and get_heightmap only see chunks loaded "
            + "on Sean's client. Auto mode (default) runs world changes without asking; each one shows in Sean's chat. Never claim a command "
            + "worked without checking the world. If a tool says the emergency stop is on, stop and tell Sean. To place a build naturally: "
            + "inspect_schematic, find_sites, place_build, then inspect_build and fix what looks wrong; undo reverts any edit.";

    private McpHttpServer server;

    @Override
    public void onInitializeClient() {
        String version = FabricLoader.getInstance().getModContainer("vcc")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
        Path configDir = FabricLoader.getInstance().getConfigDir().resolve("vcc");
        VccContext ctx = new VccContext(version, configDir);

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> ctx.messages.add(message.getString(), true, overlay,
                FeedbackCollector.isCommandKey(MessageLog.firstTranslationKey(message))));
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, ts) -> ctx.messages.add(message.getString(), false, false, false));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> ctx.safety.resetSession());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            ctx.safety.resetSession();
            ctx.confirmations.denyAll();
        });
        VccCommands.register(ctx);
        VccKeys.register(ctx);

        ToolRegistry registry = new ToolRegistry();
        add(ctx, registry, StatusTool.definition(), StatusTool.handler(ctx));
        add(ctx, registry, PlayerTool.definition(), PlayerTool.handler(ctx));
        add(ctx, registry, ReadBlocksTool.definition(), ReadBlocksTool.handler(ctx));
        add(ctx, registry, HeightmapTool.definition(), HeightmapTool.handler(ctx));
        add(ctx, registry, RecentMessagesTool.definition(), RecentMessagesTool.handler(ctx));
        add(ctx, registry, RunCommandTool.definition(), RunCommandTool.handler(ctx));
        add(ctx, registry, ScreenshotTool.definition(), ScreenshotTool.handler(ctx));
        BuildTools.register(ctx, (def, handler) -> add(ctx, registry, def, handler));
        EditEngine.register(ctx);

        try {
            TokenStore tokens = TokenStore.loadOrCreate(configDir.resolve("token"));
            ctx.tokenFile = tokens.file().toAbsolutePath();
            McpProtocol mcp = new McpProtocol(registry, ctx.safety, "vcc-fabric-client", version, INSTRUCTIONS);
            int port = PortPicker.pick(25710, 25719);
            server = new McpHttpServer(mcp, tokens, port);
            server.start();
            ctx.port = server.port();
            BridgeConfig.write(Path.of(System.getProperty("user.home")), ctx.port, ctx.tokenFile);
            ctx.bridgeJar = SetupFiles.installBridgeJar();
            SetupFiles.writeDesktopSnippet(ctx);
            LOG.info("[VCC] listening on 127.0.0.1:{} (token file {}, bridge jar {})", ctx.port, ctx.tokenFile, ctx.bridgeJar);
        } catch (Exception e) {
            ctx.serverProblem = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            LOG.error("[VCC] connection server failed to start", e);
        }
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
            if (server != null) server.close();
        });
    }

    private static boolean approved(VccContext ctx, ToolDefinition def, com.google.gson.JsonObject args) throws Exception {
        String what = def.name() + (args.size() == 0 ? "" : " " + args);
        if (what.length() > 160) what = what.substring(0, 157) + "...";
        dev.valeria.vcc.core.safety.Confirmations.Pending p = ctx.confirmations.create(what);
        ctx.main.run(() -> RunCommandTool.showPrompt(p));
        try {
            return p.decision().get(65, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return false;
        }
    }

    /** One grey chat line per world-changing call, so Sean sees what Claude is doing. */
    private static void echo(ToolDefinition def, com.google.gson.JsonObject args) {
        String what = args.has("command") && args.get("command").isJsonPrimitive() ? "/" + args.get("command").getAsString().replaceFirst("^/", "")
                : def.name() + (args.size() == 0 ? "" : " " + args);
        if (what.length() > 120) what = what.substring(0, 117) + "...";
        String line = "[VCC] Claude: " + what;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.gui != null) mc.gui.getChat().addMessage(net.minecraft.network.chat.Component.literal(line).withStyle(net.minecraft.ChatFormatting.GRAY));
        });
    }

    /** Registers a tool whose every call and outcome goes to the operation log. */
    private static void add(VccContext ctx, ToolRegistry registry, ToolDefinition def, ToolHandler handler) {
        registry.register(def, args -> {
            if (!def.readOnly()) echo(def, args);
            ToolResult r;
            try {
                // With auto mode off, every world-changing tool asks first (run_command asks inside, per command).
                if (def.destructive() && !def.name().equals("run_command") && !ctx.autoApproved() && !approved(ctx, def, args)) {
                    r = ToolResult.error("Sean denied " + def.name() + ", or didn't answer within 60 s. Nothing was changed.");
                } else {
                    r = handler.call(args);
                }
            } catch (Throwable e) {
                r = ToolResult.error(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            ctx.opsLog.append(def.name(), args, (r.isError() ? "error: " : "ok: ") + r.firstText());
            return r;
        });
    }
}
