package dev.valeria.vcc.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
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
        boolean[] wasDown = {false};
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            ctx.ticks.incrementAndGet();
            boolean fired = false;
            while (stop.consumeClick()) fired = true; // no screen open
            // Key mappings don't fire while a screen is open, and switching back from the Claude app usually shows the
            // pause menu. Poll the key there too (and in inventories), but not in chat or text screens, where End moves the cursor.
            InputConstants.Key key = KeyBindingHelper.getBoundKeyOf(stop);
            boolean screenAllows = mc.screen == null || mc.screen instanceof PauseScreen || mc.screen instanceof AbstractContainerScreen<?>;
            boolean down = screenAllows && key.getType() == InputConstants.Type.KEYSYM && key.getValue() >= 0
                    && InputConstants.isKeyDown(mc.getWindow(), key.getValue());
            if (down && !wasDown[0]) fired = true;
            wasDown[0] = down;
            if (fired && !ctx.safety.stopped()) {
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
