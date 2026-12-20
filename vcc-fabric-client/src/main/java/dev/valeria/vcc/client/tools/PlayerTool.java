package dev.valeria.vcc.client.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Optional;

public final class PlayerTool {
    private PlayerTool() {}

    public static ToolDefinition definition() {
        return new ToolDefinition("get_player",
                "Sean's player: exact position, block position, yaw/pitch, facing, dimension, game mode, health, the block under the "
                        + "crosshair, selected hotbar slot and every non-empty inventory slot (0-8 hotbar, 9-35 main, 36-39 armor, 40 offhand).",
                ToolSupport.schema("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"), true, false);
    }

    public static ToolHandler handler(VccContext ctx) {
        return args -> ctx.main.call(() -> {
            Optional<ToolResult> noWorld = ToolSupport.requireWorld();
            if (noWorld.isPresent()) return noWorld.get();
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer p = mc.player;
            JsonObject o = new JsonObject();
            o.addProperty("name", p.getName().getString());
            JsonArray pos = new JsonArray();
            pos.add(ToolSupport.round2(p.getX()));
            pos.add(ToolSupport.round2(p.getY()));
            pos.add(ToolSupport.round2(p.getZ()));
            o.add("position", pos);
            BlockPos bp = p.blockPosition();
            JsonArray block = new JsonArray();
            block.add(bp.getX());
            block.add(bp.getY());
            block.add(bp.getZ());
            o.add("blockPosition", block);
            o.addProperty("yaw", ToolSupport.round2(p.getYRot()));
            o.addProperty("pitch", ToolSupport.round2(p.getXRot()));
            o.addProperty("facing", p.getDirection().getName());
            o.addProperty("dimension", ToolSupport.dimension(mc.level));
            o.addProperty("gameMode", mc.gameMode == null ? "unknown" : mc.gameMode.getPlayerMode().getName());
            o.addProperty("health", p.getHealth());
            HitResult hit = mc.hitResult;
            if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult bhr) {
                JsonObject look = new JsonObject();
                BlockPos lp = bhr.getBlockPos();
                JsonArray lpos = new JsonArray();
                lpos.add(lp.getX());
                lpos.add(lp.getY());
                lpos.add(lp.getZ());
                look.add("position", lpos);
                look.addProperty("block", BlockStateParser.serialize(mc.level.getBlockState(lp)));
                look.addProperty("face", bhr.getDirection().getName());
                o.add("lookingAt", look);
            }
            Inventory inv = p.getInventory();
            o.addProperty("selectedSlot", inv.getSelectedSlot());
            JsonArray items = new JsonArray();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                if (s.isEmpty()) continue;
                JsonObject it = new JsonObject();
                it.addProperty("slot", i);
                it.addProperty("item", BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
                it.addProperty("count", s.getCount());
                it.addProperty("name", s.getHoverName().getString());
                items.add(it);
            }
            o.add("inventory", items);
            return ToolResult.text(o.toString());
        });
    }
}
