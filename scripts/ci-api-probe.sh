#!/usr/bin/env bash
# Prints the public signatures of the Minecraft 1.21.11 (Mojang names) and Fabric API
# classes the mod uses, read from Loom's mapped jars. Runs in CI after Loom has set up.
set -uo pipefail
JARS=$(find "$HOME/.gradle/caches/fabric-loom" .gradle/loom-cache vcc-fabric-client/.gradle/loom-cache \
  -name '*.jar' ! -name '*-sources.jar' 2>/dev/null | sort -u)
echo "== $(echo "$JARS" | wc -l) jars searched"
declare -A INDEX
for j in $JARS; do
  while read -r cls; do INDEX["$cls"]="$j"; done < <(unzip -Z1 "$j" 2>/dev/null | grep '\.class$' | grep -E '^(net/minecraft|com/mojang/blaze3d|net/fabricmc)' )
done
echo "== indexed ${#INDEX[@]} classes"
echo "== permission-related classes"
printf '%s\n' "${!INDEX[@]}" | grep -iE 'permission' | sort | head -40
probe() { # probe <class with dots> [grep -E filter]
  local path="${1//.//}.class" jar
  jar="${INDEX[$path]:-}"
  echo; echo "#### $1 ${2:+(filter: $2)}"
  if [ -z "$jar" ]; then echo "NOT FOUND"; return; fi
  if [ -n "${2:-}" ]; then javap -public -cp "$jar" "$1" 2>&1 | grep -E "$2|^(public|final|abstract).*(class|interface|record|enum)"
  else javap -public -cp "$jar" "$1" 2>&1; fi
}
probe net.minecraft.client.Screenshot
probe net.minecraft.client.KeyMapping 'KeyMapping\(|Category|consumeClick|isDown'
probe 'net.minecraft.client.KeyMapping$Category'
probe net.minecraft.client.multiplayer.ClientPacketListener '[Cc]ommand'
probe net.minecraft.commands.arguments.blocks.BlockStateParser 'serialize'
probe net.minecraft.network.chat.ClickEvent
probe 'net.minecraft.network.chat.ClickEvent$RunCommand'
probe 'net.minecraft.network.chat.HoverEvent$ShowText'
probe net.minecraft.network.chat.Style 'with(Click|Hover|Color|Bold)'
probe net.minecraft.network.chat.Component 'literal|empty'
probe net.minecraft.network.chat.MutableComponent 'withStyle|append'
probe net.minecraft.client.player.LocalPlayer '[Pp]ermission'
probe net.minecraft.world.entity.player.Player '[Pp]ermission|getInventory|displayClientMessage|sendSystemMessage|isCreative'
probe net.minecraft.client.Minecraft 'getMainRenderTarget|execute|isSameThread|getConnection|public .* (gui|options|level|player|gameMode|screen);|getWindow|getInstance|getCameraEntity|isPaused|getSingleplayerServer|isLocalServer'
probe net.minecraft.client.Options 'hideGui|renderDistance'
probe com.mojang.blaze3d.platform.NativeImage 'write|asByteArray|getWidth|getHeight|resize|close|getPixel|NativeImage\('
probe net.minecraft.client.multiplayer.ClientChunkCache 'hasChunk|getChunk'
probe net.minecraft.client.multiplayer.ClientLevel 'getChunkSource|dimension|getHeight'
probe net.minecraft.world.level.Level 'hasChunk|dimension|getHeight|getMinY|getMaxY|isLoaded|getBlockState'
probe net.minecraft.world.level.LevelReader 'getHeight|hasChunk'
probe net.minecraft.world.level.LevelHeightAccessor
probe net.minecraft.client.gui.components.ChatComponent 'addMessage'
probe net.minecraft.client.gui.Gui 'getChat'
probe net.minecraft.world.entity.player.Inventory 'getSelected|getContainerSize|getItem|getSelectedSlot|getNonEquipmentItems'
probe net.minecraft.resources.ResourceKey 'identifier|location'
probe net.minecraft.resources.Identifier 'toString|getPath|getNamespace|fromNamespaceAndPath'
probe net.minecraft.client.multiplayer.MultiPlayerGameMode 'getPlayerMode'
probe net.minecraft.world.level.GameType 'getName|getSerializedName'
probe net.minecraft.world.entity.Entity 'getX\(|getY\(|getZ\(|getYRot\(|getXRot\(|blockPosition|level\(|position\('
probe net.minecraft.world.level.block.state.BlockState
probe net.minecraft.world.level.block.state.BlockBehaviour\$BlockStateBase 'isAir|getFluidState|public boolean is\(|blocksMotion'
probe net.minecraft.world.level.material.FluidState 'is\(|isEmpty|isSource'
probe net.minecraft.tags.BlockTags 'LEAVES'
probe net.minecraft.tags.FluidTags 'WATER|LAVA'
probe net.minecraft.world.item.ItemStack 'getCount|getItem\(|isEmpty|getHoverName|getDisplayName'
probe net.minecraft.core.registries.BuiltInRegistries ' ITEM| BLOCK'
probe net.minecraft.core.Registry 'getKey'
probe net.minecraft.world.level.levelgen.Heightmap\$Types
probe net.minecraft.core.BlockPos 'BlockPos\(|MutableBlockPos|public .* set\('
probe 'net.minecraft.core.BlockPos$MutableBlockPos' 'MutableBlockPos\(|public .* set\('
probe net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
probe net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
probe net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
probe net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
probe net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
probe 'net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents$Game'
probe 'net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents$Chat'
probe net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
probe net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
probe 'net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents$EndTick'
probe net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
probe 'net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents$Join'
probe 'net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents$Disconnect'
probe net.fabricmc.loader.api.FabricLoader 'getConfigDir|getInstance|getModContainer'
probe com.mojang.blaze3d.platform.Window 'handle|getWindow\(|long'
probe com.mojang.blaze3d.platform.InputConstants 'isKeyDown|getKey\('
probe 'com.mojang.blaze3d.platform.InputConstants$Key' 'getValue|getType'
probe net.minecraft.client.gui.screens.PauseScreen 'class'
probe net.minecraft.client.gui.screens.ChatScreen 'class'
probe net.minecraft.client.gui.screens.inventory.AbstractContainerScreen 'class'
probe net.minecraft.network.chat.Component 'getContents|getSiblings'
probe net.minecraft.network.chat.contents.TranslatableContents 'getKey|getArgs'
probe net.minecraft.util.StringUtil 'isAllowedChatCharacter'
probe net.minecraft.client.player.LocalPlayer 'isSpectator|isCreative'
probe net.minecraft.world.entity.player.Player 'isSpectator'
exit 0
