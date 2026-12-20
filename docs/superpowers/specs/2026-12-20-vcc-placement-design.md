# VCC stage 2+3 slice: natural castle placement

Date: 2026-12-20. Owner: Sean. Status: approved in chat ("you do it so update the mod").

## Intent

Sean wants Claude to place castles and other VCC builds into his world so they look like they belong:
no floating corners, no buried gates, no cut-flat squares with sheer edges, no keeps on trees or water.
Claude does the placing and the terrain work itself, then checks it with screenshots. No gameplay
mechanics in this slice.

## Decisions

| Topic | Decision | Who |
|---|---|---|
| Who places | Claude pastes the build and shapes the land, in game | Sean |
| Approval | No Allow/Deny while Sean is in Minecraft: auto mode on by default and saved | Sean |
| Safety nets kept | Chat line per action, End/`/vcc stop` cancels a running job, backup before every edit, `undo` | Claude |
| Where edits run | Single player only, through the integrated server, and only when the world allows cheats. Servers wait for stage 4 | Claude |
| Paste engine | Vanilla `StructureTemplate`: keeps chests, signs and banners, upgrades old data versions. Big builds go in 32x32x32 pieces, a few per tick | Claude |
| Schematic sources | `.minecraft/schematics` (Litematica), `config/worldedit/schematics`, `config/vcc/schematics`; `.litematic`, `.schem`, `.nbt` | Claude |
| Turning auto mode back on | Needs a typed code, so a clickable server chat line can't flip it | Claude |

## How placement works

1. `inspect_schematic`: size, footprint (columns with blocks in the bottom layers), base depth, gate
   (lowest door or opening), block counts.
2. `find_sites` over an area Sean's client has loaded: for each candidate position and rotation,
   compute from the heightmap: base Y (40th percentile of ground under the footprint), cut volume
   (ground above base), fill volume (air below base under the footprint), height spread, water and
   tree columns, voids under the footprint, prominence (site higher than its surroundings: castles
   sit on hills), and the slope in front of the gate (open, downhill approach). Return the best few
   with the reasons.
3. `paste_schematic` at the chosen spot: backup, then batched paste, then report.
4. `blend_terrain` around the footprint: foundation fill under the walls down to the ground, then a
   transition ring whose height eases from the base to the existing ground over a radius, with an
   irregular edge (no straight runs over 7 blocks), surface blocks taken from the surrounding
   ground, and a dirt layer under grass. Trees inside the footprint are removed.
5. `inspect_build`: screenshots from four corners and above.

Research behind these rules (castles on raised ground, walls following the land, seven-block rule,
double-layer terrain, gradients through coarse dirt and gravel, approach roads to the gate) goes into
the vcc-dev skill with sources.

## Non-goals

Gameplay mechanics; multiplayer editing; entities stored in schematics (skipped and reported);
generating castles.
