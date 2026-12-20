package dev.valeria.vcc.client.tools;

import com.google.gson.JsonElement;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.safety.CommandPolicy;
import dev.valeria.vcc.core.safety.Confirmations;
import dev.valeria.vcc.core.safety.FeedbackCollector;
import dev.valeria.vcc.core.safety.RateLimiter;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.time.Clock;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Runs one command as Sean. World-changing commands wait for Allow/Deny in chat unless trust mode is on. */
public final class RunCommandTool {
    public static final int MAX_LENGTH = 256;
    public static final long FEEDBACK_MS = 1500;
    /** Lines vanilla prints when a command fails to parse or run. */
    private static final Pattern FAILURE = Pattern.compile(
            "Unknown or incomplete command|Incorrect argument|<--\\[HERE\\]|You do not have permission|Unknown (block|item|entity)|"
                    + "Expected |Invalid |No entity was found|No player was found|That position is not loaded|Could not set the block|"
                    + "Too many blocks in the specified area|Cannot place blocks outside of the world", Pattern.CASE_INSENSITIVE);

    private static final Object ONE_AT_A_TIME = new Object();
    private static final RateLimiter LIMIT = new RateLimiter(5, Clock.systemUTC());

    private RunCommandTool() {}

    public static ToolDefinition definition() {
        return new ToolDefinition("run_command",
                "Runs one Minecraft command as Sean (with or without the leading slash, max 256 characters) and returns the "
                        + "system messages that come back within 1.5 s. Read-only commands (seed, list, help, locate, data get, "
                        + "time query, one-argument gamerule, scoreboard objectives list, and tp/teleport @s in creative or spectator) "
                        + "run at once. Anything "
                        + "else runs at once while auto mode is on (the default); with auto mode off it shows Sean an Allow/Deny prompt "
                        + "and waits up to 60 s. "
                        + "Uses Sean's own permissions; it never bypasses them. Client-side commands such as /vcc are refused. "
                        + "No feedback does not prove success: check the world with read_blocks.",
                ToolSupport.schema("{\"type\":\"object\",\"properties\":{\"command\":{\"type\":\"string\",\"maxLength\":256}},\"required\":[\"command\"],\"additionalProperties\":false}"),
                false, true);
    }

    public static ToolHandler handler(VccContext ctx) {
        return args -> {
            JsonElement raw = args.get("command");
            if (raw == null || !raw.isJsonPrimitive()) return ToolResult.error("command is required");
            String cmd = CommandPolicy.normalise(raw.getAsString());
            if (cmd.isEmpty()) return ToolResult.error("command is empty");
            if (cmd.length() > MAX_LENGTH) return ToolResult.error("command is longer than " + MAX_LENGTH + " characters");
            int bad = CommandPolicy.disallowedCharAt(cmd);
            if (bad >= 0) {
                return ToolResult.error(String.format("Character %d (U+%04X) isn't allowed in commands: the server would "
                        + "disconnect Sean. Remove section signs (\u00a7), tabs, newlines and control characters.", bad, (int) cmd.charAt(bad)));
            }
            return execute(ctx, cmd, true);
        };
    }

    /**
     * Shared by run_command and the screenshot tool's camera moves.
     * @param confirmable false only for internal tp @s camera moves
     */
    public static ToolResult execute(VccContext ctx, String cmd, boolean confirmable) throws Exception {
        Set<String> clientRoots = ctx.main.call(RunCommandTool::clientCommandRoots);
        if (CommandPolicy.isClientSide(cmd, clientRoots))
            return ToolResult.error("/" + CommandPolicy.root(cmd) + " is a client-side command. Claude can't run client commands (including /vcc); ask Sean.");
        Optional<ToolResult> noWorld = ctx.main.call(ToolSupport::requireWorld);
        if (noWorld.isPresent()) return noWorld.get();
        if (!LIMIT.tryAcquire()) return ToolResult.error("Too many commands: at most 5 per second. Wait a moment.");

        if (CommandPolicy.disallowedCharAt(cmd) >= 0) return ToolResult.error("Command has a character the server would kick for");
        boolean creativeOrSpectator = ctx.main.call(() -> {
            var p = Minecraft.getInstance().player;
            return p != null && (p.isCreative() || p.isSpectator());
        });
        boolean asked = false;
        if (confirmable && CommandPolicy.needsConfirmation(cmd, creativeOrSpectator) && !ctx.autoApproved()) {
            Confirmations.Pending p = ctx.confirmations.create("/" + cmd);
            ctx.main.run(() -> showPrompt(p));
            boolean allowed;
            try {
                allowed = p.decision().get(65, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                allowed = false;
            }
            if (!allowed) return ToolResult.error("Sean denied /" + cmd + ", or didn't answer within 60 s. Nothing was run.");
            asked = true;
        }
        FeedbackCollector.Result feedback;
        synchronized (ONE_AT_A_TIME) {
            ctx.main.run(() -> {
                // Checked here, on the game thread that also handles End and /vcc stop, right before sending.
                ctx.safety.checkNotStopped();
                ClientPacketListener conn = Minecraft.getInstance().getConnection();
                if (conn == null) throw new IllegalStateException("Not connected to a world");
                ctx.messages.feedback().open(System.currentTimeMillis(), FEEDBACK_MS);
                conn.sendCommand(cmd);
            });
            Thread.sleep(FEEDBACK_MS + 50);
            feedback = ctx.messages.feedback().closeResult();
        }
        StringBuilder b = new StringBuilder("Sent /").append(cmd);
        if (asked) b.append(" (Sean allowed it)");
        boolean failed = false;
        if (feedback.command().isEmpty()) {
            b.append("\nNo command feedback within 1.5 s. The command may still have worked (some commands are silent, "
                    + "or sendCommandFeedback is off). Check the result in the world.");
        } else {
            b.append("\nFeedback:");
            for (String line : feedback.command()) {
                b.append("\n").append(line);
                if (FAILURE.matcher(line).find()) failed = true;
            }
        }
        if (!feedback.other().isEmpty()) {
            b.append("\nOther server messages in the same 1.5 s (may be unrelated, may come from other players):");
            for (String line : feedback.other()) b.append("\n  ").append(line);
        }
        return failed ? ToolResult.error(b.toString()) : ToolResult.text(b.toString());
    }

    /** Root names of every client-side command (Fabric's dispatcher). Game thread only. */
    private static Set<String> clientCommandRoots() {
        Set<String> roots = new HashSet<>();
        CommandDispatcher<FabricClientCommandSource> d = ClientCommandManager.getActiveDispatcher();
        if (d != null) for (CommandNode<FabricClientCommandSource> n : d.getRoot().getChildren()) roots.add(n.getName().toLowerCase());
        return roots;
    }

    /** Shows the Allow/Deny line in chat. Game thread only. */
    public static void showPrompt(Confirmations.Pending p) {
        Minecraft mc = Minecraft.getInstance();
        MutableComponent allow = Component.literal("[Allow]").withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand("/vcc allow " + p.id()))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Run " + p.summary()))));
        MutableComponent deny = Component.literal("[Deny]").withStyle(s -> s.withColor(ChatFormatting.RED).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand("/vcc deny " + p.id()))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Don't run it"))));
        MutableComponent msg = Component.literal("[VCC] Claude wants to run: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(p.summary()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal("  "))
                .append(allow)
                .append(Component.literal(" "))
                .append(deny)
                .append(Component.literal("  (or type /vcc allow " + p.id() + ", 60 s)").withStyle(ChatFormatting.GRAY));
        mc.gui.getChat().addMessage(msg);
    }
}
