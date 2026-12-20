# VCC Development Toolkit

Tools that let Claude build and test Valeria Combat Championships content inside Minecraft.

- Design: `docs/superpowers/specs/2026-12-20-vcc-toolkit-design.md`
- Stage 1 plan (connection mod): `docs/superpowers/plans/2026-12-20-vcc-stage1-connection.md`

Download the latest test build from the **dev** release on the Releases page.

## Stage 1: connect Claude to your game

1. Download `vcc-fabric-client-0.1.0.jar` from the **dev** release (Releases page).
2. In the Modrinth app, open your Fabric 1.21.11 profile, make sure **Fabric API** is installed, then drop the jar into the profile's `mods` folder.
3. Launch and open your test world. Type `/vcc status`: it shows the port (25710 unless taken).
4. Type `/vcc setup` and follow it: add the `vcc` entry from `~/.vcc/claude_desktop_config_snippet.json` to the Claude app (Settings > Developer > Edit Config), then restart the Claude app.
5. Keep Minecraft running while Claude works. Press **End** or type `/vcc stop` to block Claude instantly; `/vcc resume` undoes it.

World-changing commands ask you first with **[Allow] [Deny]** in chat. `/vcc trust on` skips the prompts until you leave the world.
Every tool call is logged to `config/vcc/logs/ops-YYYY-MM-DD.jsonl`.
