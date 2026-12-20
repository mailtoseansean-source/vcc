# VCC Development Toolkit

Tools that let Claude build and test Valeria Combat Championships content inside Minecraft.

- Design: `docs/superpowers/specs/2026-12-20-vcc-toolkit-design.md`
- Stage 1 plan (connection mod): `docs/superpowers/plans/2026-12-20-vcc-stage1-connection.md`

Download the latest test build from the **dev** release on the Releases page.

## Stage 1: connect Claude to your game

1. Download `vcc-fabric-client-0.1.0.jar` from the **dev** release (Releases page).
2. In the Modrinth app, open your Fabric 1.21.11 profile, make sure **Fabric API** is installed, then drop the jar into the profile's `mods` folder.
3. Launch and open your test world. Type `/vcc status`: it shows the port (25710 unless taken).
4. Double-click `vcc-toolkit.mcpb` (from `vcc-desktop-extension/`, packed with `npx @anthropic-ai/mcpb pack`) and press Install in the Claude app. Nothing to edit. (By hand instead: `/vcc setup` shows the config entry to add under Settings > Developer > Edit Config.)
5. Press **F3+P** once in game so Minecraft doesn't pause (and show the pause menu) when you switch to the Claude app. Screenshots can't see through menus.
6. Keep Minecraft running while Claude works. Press **End** (works in game, in the pause menu and in inventories; not while typing in chat) or type `/vcc stop` to block Claude instantly; `/vcc resume` undoes it.

Auto mode is on by default: Claude acts without Allow/Deny prompts and every action shows as a grey line in chat. `/vcc auto off` brings the prompts back; `/vcc auto on` gives you a code to turn them off again.

Placing builds (single player, cheats on): put schematics in `.minecraft/schematics`, then ask Claude to place one. It finds a natural spot, reshapes the ground, pastes, and checks it with screenshots. Every edit is backed up in the world folder (`vcc-backups`), and Claude can `undo` any of them.
Every tool call is logged to `config/vcc/logs/ops-YYYY-MM-DD.jsonl`.
