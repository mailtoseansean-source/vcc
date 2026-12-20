package dev.valeria.vcc.client.tools;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.image.ImageSizing;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Captures the game view as PNG, optionally from a camera pose reached with tp @s. */
public final class ScreenshotTool {
    public static final int MAX_SIDE = 1280;

    private ScreenshotTool() {}

    public static ToolDefinition definition() {
        return new ToolDefinition("take_screenshot",
                "Captures what Sean's game shows, scaled to at most 1280 px on the long side. hideHud (default true) hides the "
                        + "HUD, hand and chat. With pose {x,y,z,yaw,pitch} the player is moved there with /tp @s (needs operator "
                        + "permission on servers; in creative or spectator to avoid falling), waits settleTicks (default 20) for "
                        + "chunks to render, captures, then returns to where Sean was unless returnAfter is false. yaw: 0 south, "
                        + "90 west, 180 north, -90 east; pitch: 90 straight down, -90 straight up.",
                ToolSupport.schema("""
                        {"type":"object","properties":{
                          "pose":{"type":"object","properties":{"x":{"type":"number"},"y":{"type":"number"},"z":{"type":"number"},
                                  "yaw":{"type":"number"},"pitch":{"type":"number","minimum":-90,"maximum":90}},
                                  "required":["x","y","z","yaw","pitch"],"additionalProperties":false},
                          "settleTicks":{"type":"integer","minimum":0,"maximum":200},
                          "hideHud":{"type":"boolean"},
                          "returnAfter":{"type":"boolean"}},
                         "additionalProperties":false}"""), true, false);
    }

    private record Pose(double x, double y, double z, double yaw, double pitch) {
        String tp() {
            return String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f %.2f %.2f", x, y, z, yaw, pitch);
        }
    }

    public static ToolHandler handler(VccContext ctx) {
        return args -> {
            boolean hideHud = ToolSupport.boolArg(args, "hideHud", true);
            boolean returnAfter = ToolSupport.boolArg(args, "returnAfter", true);
            int settle = ToolSupport.intArg(args, "settleTicks", 20, 0, 200);
            Pose target = null;
            if (args.has("pose") && args.get("pose").isJsonObject()) {
                JsonObject p = args.getAsJsonObject("pose");
                double pitch = ToolSupport.doubleArg(p, "pitch");
                if (pitch < -90 || pitch > 90) return ToolResult.error("pitch must be between -90 and 90");
                target = new Pose(ToolSupport.doubleArg(p, "x"), ToolSupport.doubleArg(p, "y"), ToolSupport.doubleArg(p, "z"),
                        ToolSupport.doubleArg(p, "yaw"), pitch);
            }
            Optional<ToolResult> noWorld = ctx.main.call(ToolSupport::requireWorld);
            if (noWorld.isPresent()) return noWorld.get();

            Pose original = ctx.main.call(() -> {
                LocalPlayer pl = Minecraft.getInstance().player;
                return new Pose(pl.getX(), pl.getY(), pl.getZ(), pl.getYRot(), pl.getXRot());
            });
            String note = "";
            if (target != null) {
                ToolResult moved = RunCommandTool.execute(ctx, target.tp(), false);
                if (moved.isError()) return moved;
                ctx.waitTicks(Math.max(settle, 2), settle * 150L + 3000);
                Pose t = target;
                double off = ctx.main.call(() -> {
                    LocalPlayer pl = Minecraft.getInstance().player;
                    return Math.sqrt(Math.pow(pl.getX() - t.x, 2) + Math.pow(pl.getY() - t.y, 2) + Math.pow(pl.getZ() - t.z, 2));
                });
                if (off > 1.5) {
                    return ToolResult.error(String.format(Locale.ROOT,
                            "The camera didn't reach the pose (player is %.1f blocks away). On servers /tp needs operator permission; "
                                    + "the player may also have fallen if not in creative or spectator.", off));
                }
            } else if (settle > 0 && args.has("settleTicks")) {
                ctx.waitTicks(settle, settle * 150L + 3000);
            }

            Path tmp = ctx.configDir.resolve("tmp");
            Files.createDirectories(tmp);
            Path file = tmp.resolve("shot-" + System.nanoTime() + ".png");
            CompletableFuture<int[]> done = new CompletableFuture<>();
            boolean[] oldHide = new boolean[1];
            try {
                ctx.main.run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    oldHide[0] = mc.options.hideGui;
                    mc.options.hideGui = hideHud;
                });
                ctx.waitTicks(3, 3000);
                Thread.sleep(100);
                ctx.main.run(() -> Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget(), image -> {
                    try (NativeImage src = image) {
                        int[] size = ImageSizing.fit(src.getWidth(), src.getHeight(), MAX_SIDE);
                        if (size[0] == src.getWidth() && size[1] == src.getHeight()) {
                            src.writeToFile(file);
                        } else {
                            try (NativeImage scaled = new NativeImage(size[0], size[1], false)) {
                                src.resizeSubRectTo(0, 0, src.getWidth(), src.getHeight(), scaled);
                                scaled.writeToFile(file);
                            }
                        }
                        done.complete(size);
                    } catch (Throwable t) {
                        done.completeExceptionally(t);
                    }
                }));
                int[] size = done.get(10, TimeUnit.SECONDS);
                byte[] png = Files.readAllBytes(file);
                if (target != null) {
                    note = String.format(Locale.ROOT, " from x=%.1f y=%.1f z=%.1f yaw=%.0f pitch=%.0f", target.x, target.y, target.z, target.yaw, target.pitch);
                }
                return ToolResult.image(png, "Screenshot " + size[0] + "x" + size[1] + note);
            } finally {
                try {
                    ctx.main.run(() -> Minecraft.getInstance().options.hideGui = oldHide[0]);
                } catch (Exception ignored) {
                    // the game may be closing
                }
                Files.deleteIfExists(file);
                if (target != null && returnAfter) {
                    try {
                        RunCommandTool.execute(ctx, original.tp(), false);
                    } catch (Exception ignored) {
                        // reported by the operation log; Sean can fly back
                    }
                }
            }
        };
    }
}
