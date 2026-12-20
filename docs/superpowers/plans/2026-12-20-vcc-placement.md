# Natural Placement Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans. Steps use `- [ ]`.

**Goal:** Claude can inspect a schematic, find a natural site, paste it with backup and undo, blend the terrain, and check it, with no approval prompts in game.

**Architecture:** Pure logic in `vcc-core` (NBT, schematic readers, rotation, site scoring, blend planning, journal, settings), tested here with fixtures made by Python's nbtlib/litemapy. Game code in `vcc-fabric-client` runs edits on the integrated server thread in batches using vanilla `StructureTemplate`.

**Spec:** `docs/superpowers/specs/2026-12-20-vcc-placement-design.md`

## Global Constraints
- Minecraft 1.21.11, Fabric, Mojang names, Java 21; package `dev.valeria.vcc`; no Minecraft imports in core.
- Editing tools refuse outside single player or when cheats are off.
- Every edit takes a backup first and gets an operation id that `undo` accepts.
- Every tool call in auto mode prints one grey chat line naming the action.
- Max per edit: 256 x 384 x 256 blocks; per paste: the schematic size.

## Review Focus
1. End pressed in the middle of a paste: the job stops within a tick, the partial result stays, undo restores everything.
2. A schematic from an older version (DataVersion lower than 1.21.11's): blocks upgrade instead of turning to air.
3. Unknown block ids or entities in a schematic: reported by name, never a crash.
4. find_sites over unloaded chunks: error naming them, never treated as flat ground.
5. Undo after Sean changed the area by hand: it restores the backup anyway and says so.

### Task 1: Auto mode
Core `safety/Settings` (load/save `config/vcc/settings.json`, `autoApprove` default true); SafetyState trust replaced by settings; `/vcc auto on|off|confirm <code>`; chat echo per tool call. Tests: settings round trip, default true, corrupt file falls back to defaults.

### Task 2: NBT
Core `nbt/Nbt` read/write (gzip and raw, all tag types incl. long arrays). Tests: round trip; read a nbtlib-written file.

### Task 3: Schematic readers
Core `schematic/Schematic` (size, palette, indices y-z-x, block entities with local positions and raw NBT, entity count, dataVersion) and readers for Sponge v1-3, Litematica (regions merged, packed bits), vanilla structure. Tests against fixtures from mcbuild.py/litemapy.

### Task 4: Geometry and structure export
`schematic/Footprint` (bottom mask, base depth, gate), `edit/Rotations` (rotate positions and boxes by 0/90/180/270 about the origin), `edit/Pieces` (split into <=32^3 pieces with rotated offsets), `schematic/StructureExport` (vanilla structure NBT for one piece, air optional). Tests.

### Task 5: Site scoring and blend planning
`terrain/HeightGrid`, `terrain/SiteScorer`, `terrain/BlendPlanner`. Tests: flat ground scores best for spread, a hill scores prominence, water and voids penalised, gate faces downhill; blend never steps more than 1 block per column on gentle settings, no straight edge over 7.

### Task 6: Operation journal
`edit/Journal` (ops JSON: id, kind, world, box, backup files, time, status). Tests.

### Task 7: Client edit engine
Integrated-server job runner (per-tick budget, progress in action bar, cancel on stop), backups and undo via StructureTemplate, cheats check.

### Task 8: Client tools
list_schematics, inspect_schematic, find_sites, paste_schematic, clear_box, fill_box, blend_terrain, undo, list_operations, inspect_build. CI compile.

### Task 9: Docs and skill
Skill placement guide with sources, checklist part 2, README.
