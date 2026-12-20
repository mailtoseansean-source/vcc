package dev.valeria.vcc.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.nio.file.Path;

/** /vcc status | setup | stop | resume | auto on|off|confirm | allow <id> | deny <id>. Client-side only; Claude can't run these. */
public final class VccCommands {
    private VccCommands() {}

    public static void register(VccContext ctx) {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
                ClientCommandManager.literal("vcc")
                        .executes(c -> status(ctx, c))
                        .then(ClientCommandManager.literal("status").executes(c -> status(ctx, c)))
                        .then(ClientCommandManager.literal("setup").executes(c -> setup(ctx, c)))
                        .then(ClientCommandManager.literal("stop").executes(c -> {
                            ctx.safety.stop("/vcc stop");
                            ctx.confirmations.denyAll();
                            c.getSource().sendFeedback(Component.literal("[VCC] Emergency stop ON. Claude can't use any tool until /vcc resume.").withStyle(ChatFormatting.RED));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("resume").executes(c -> {
                            ctx.safety.resume();
                            c.getSource().sendFeedback(Component.literal("[VCC] Resumed. Claude can use its tools again.").withStyle(ChatFormatting.GREEN));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("auto")
                                .then(ClientCommandManager.literal("off").executes(c -> {
                                    try {
                                        ctx.settings.setAutoApprove(false);
                                        ctx.safety.setTrust(false);
                                        c.getSource().sendFeedback(Component.literal("[VCC] Auto mode OFF: world changes ask you with Allow/Deny first.").withStyle(ChatFormatting.GREEN));
                                    } catch (java.io.IOException e) {
                                        c.getSource().sendError(Component.literal("[VCC] Couldn't save the setting: " + e.getMessage()));
                                    }
                                    return 1;
                                }))
                                .then(ClientCommandManager.literal("on").executes(c -> {
                                    // A typed code, so a clickable server chat line can't turn auto mode on in one click.
                                    String code = ctx.safety.beginTrust(System.currentTimeMillis());
                                    c.getSource().sendFeedback(Component.literal("[VCC] To let Claude act without asking, type /vcc auto confirm " + code + " within 30 s.").withStyle(ChatFormatting.GOLD));
                                    return 1;
                                }))
                                .then(ClientCommandManager.literal("confirm")
                                        .then(ClientCommandManager.argument("code", StringArgumentType.word()).executes(c -> {
                                            if (ctx.safety.confirmTrust(StringArgumentType.getString(c, "code"), System.currentTimeMillis())) {
                                                try {
                                                    ctx.settings.setAutoApprove(true);
                                                } catch (java.io.IOException e) {
                                                    c.getSource().sendError(Component.literal("[VCC] On for this session only; couldn't save: " + e.getMessage()));
                                                }
                                                c.getSource().sendFeedback(Component.literal("[VCC] Auto mode ON: Claude acts without asking. Every action shows in chat. End or /vcc stop blocks everything.").withStyle(ChatFormatting.GOLD));
                                            } else {
                                                c.getSource().sendError(Component.literal("[VCC] Wrong or expired code. Type /vcc auto on again."));
                                            }
                                            return 1;
                                        }))))
                        .then(ClientCommandManager.literal("allow")
                                .then(ClientCommandManager.argument("id", StringArgumentType.word()).executes(c -> answer(ctx, c, true))))
                        .then(ClientCommandManager.literal("deny")
                                .then(ClientCommandManager.argument("id", StringArgumentType.word()).executes(c -> answer(ctx, c, false))))));
    }

    private static int answer(VccContext ctx, CommandContext<FabricClientCommandSource> c, boolean allow) {
        String id = StringArgumentType.getString(c, "id");
        if (ctx.confirmations.resolve(id, allow)) {
            c.getSource().sendFeedback(Component.literal(allow ? "[VCC] Allowed." : "[VCC] Denied.").withStyle(allow ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        } else {
            c.getSource().sendError(Component.literal("[VCC] No open request " + id + " (already answered or timed out after 60 s)."));
        }
        return 1;
    }

    private static int status(VccContext ctx, CommandContext<FabricClientCommandSource> c) {
        var s = c.getSource();
        if (ctx.serverProblem != null) {
            s.sendError(Component.literal("[VCC] Connection server NOT running: " + ctx.serverProblem));
        } else {
            s.sendFeedback(Component.literal("[VCC] " + ctx.version + " listening on 127.0.0.1:" + ctx.port).withStyle(ChatFormatting.AQUA));
        }
        s.sendFeedback(Component.literal("Emergency stop: " + (ctx.safety.stopped() ? "ON" : "off") + "   Auto mode: " + (ctx.autoApproved() ? "ON (no prompts)" : "off (Allow/Deny)")));
        s.sendFeedback(Component.literal("Token file: " + ctx.tokenFile).withStyle(ChatFormatting.GRAY));
        s.sendFeedback(Component.literal("Operation log: " + ctx.opsLog.dir()).withStyle(ChatFormatting.GRAY));
        s.sendFeedback(Component.literal("Type /vcc setup to connect Claude. Press End (or /vcc stop) to block Claude at once.").withStyle(ChatFormatting.GRAY));
        return 1;
    }

    private static MutableComponent copyable(String label, String text) {
        return Component.literal(label).withStyle(st -> st.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent.CopyToClipboard(text))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to copy"))));
    }

    private static int setup(VccContext ctx, CommandContext<FabricClientCommandSource> c) {
        var s = c.getSource();
        Path snippet = SetupFiles.desktopSnippet();
        s.sendFeedback(Component.literal("[VCC] Connect Claude to this game:").withStyle(ChatFormatting.GOLD));
        s.sendFeedback(Component.literal("Claude desktop app: Settings > Developer > Edit Config, add the \"vcc\" entry from ").append(copyable("this file", snippet.toString()))
                .append(Component.literal(" (" + snippet + "), save, then restart the Claude app.")));
        s.sendFeedback(Component.literal("Claude Code: ").append(copyable("[copy command]", SetupFiles.claudeCodeCommand(ctx))));
        s.sendFeedback(Component.literal("Minecraft must be running for Claude to connect. The bridge jar is " + ctx.bridgeJar).withStyle(ChatFormatting.GRAY));
        return 1;
    }
}
