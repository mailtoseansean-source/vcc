package dev.valeria.vcc.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

/** Emergency stop key, End by default (rebind in Options > Controls > Key Binds > VCC Toolkit). */
public final class VccKeys {
    private VccKeys() {}

    public static void register(VccContext ctx) {
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("vcc", "main"));
        KeyMapping stop = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.vcc.emergency_stop", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_END, category));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            ctx.ticks.incrementAndGet();
            while (stop.consumeClick()) {
                ctx.safety.stop("End key");
                ctx.confirmations.denyAll();
                if (mc.gui != null) {
                    mc.gui.getChat().addMessage(Component.literal("[VCC] Emergency stop ON. Claude can't use any tool until you type /vcc resume.")
                            .withStyle(ChatFormatting.RED));
                }
            }
        });
    }
}
