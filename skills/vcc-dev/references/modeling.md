# Blockbench models, textures and animations

Status 2026-12-20: Blockbench is installed and was running. Claude has not controlled it yet (computer use
approval pending). No MCP connector for Blockbench is installed.

## Routes into Blockbench

| Route | What it can do | Status |
|---|---|---|
| Computer use, `full` tier | Click and type in Blockbench's own window: menus, panels, plugin loading, export dialogs | needs Sean's approval |
| Blockbench MCP plugin (jasonjgardner/blockbench-mcp-plugin) | Desktop plugin with an MCP server inside Blockbench (default endpoint `:3000/bb-mcp`); also a headless stdio server that edits `.bbmodel` files without Blockbench | not installed. Community plugin, third party: Sean decides |
| Files | Write `.bbmodel`, model JSON and textures in the workspace, copy them to the PC with the folder bridge | works for any folder Sean grants |

Plugin install, if Sean approves: Blockbench desktop, File > Plugins > Load Plugin from URL,
`https://jasonjgardner.github.io/blockbench-mcp-plugin/mcp.js`. The Claude desktop app takes local stdio connectors,
so an HTTP endpoint needs a stdio bridge; confirm the setup from the plugin's README first.

## Before the first real model

Research and record here:

1. The 1.21.11 item and block model format and where each file goes in a resource pack (item model definitions,
   model JSON, textures, the `item_model` component). Check against the current Minecraft wiki.
2. How a Paper server ships a resource pack to players (no client mods), and how a Fabric mod packs the same assets.
3. Entity and boss models without client mods (display entities or similar) versus with a mod.
4. Blockbench export settings for each target, and texture size and palette rules.

## Quality loop

Render or screenshot the model from several angles, compare with the reference, list every difference, fix, repeat.
In-game check: load the resource pack on the test world and screenshot the item or entity with `take_screenshot`.
