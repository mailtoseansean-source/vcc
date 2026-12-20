# Placement decisions and deferred items

Calls made while building the placement tools without asking Sean, the review fixes, and what was left for later.

## Rulings
- Task 1: complete (Settings + 3 tests; /vcc auto on|off|confirm; chat echo) — Ruling: chat echo only for non-read-only tools, so reads don't spam chat — cost if wrong: Sean doesn't see reads
- Task 4: complete (Footprint, Rotations, Pieces, StructureExport + 9 tests) — Ruling: DataVersion omitted when unknown; client adds the current one — cost if wrong: v1 Sponge files treated as current
- Task 5: complete (HeightGrid, SiteScorer, BlendPlanner + 12 tests) — Ruling: blend edge noise tuned for slope over irregularity: 35/40 seeds keep every 8-column run irregular, steepest step 3 for an 8-block raise — cost if wrong: an occasional straight 8-run on the faint outer edge
- Task 7-8: code done; CI run 50655979993 BUILD SUCCESSFUL, 145 core tests; not run in game — Ruling: place_build does backup + trees + blend + paste as ONE op so undo reverts all of it; blend runs before paste so cutting can't delete the build — cost if wrong: none
- Final: Ruling: client-only fixes have no unit tests (they need Minecraft); each has a checklist line instead — cost if wrong: a fix that compiles but misbehaves shows up in the in-game test, on a copy of the world

## Fixed after the code review
- 5 RUNNING ops reload as CANCELLED; edit tools check for a running edit before opening an op and mark it FAILED on errors — runningOpsBecomeCancelledOnLoad RED→GREEN, suite 154/154
- 10 settings fail closed and write atomically — corruptFileFailsClosed, saveLeavesNoTempFile RED→GREEN, suite 154/154
- 7 NBT memory budget (256 MB, charged before allocating) — hugeListOfEmptyCompoundsIsRejectedQuickly RED→GREEN; client catches Throwable in tool calls and the edit engine
- 2 backup box built from every column's touched range — ColumnRangeTest (5) RED→GREEN; client uses Terraform.touchedY (compile-verified)
- 9 sample margin = BlendPlanner.reach(maxRadius) + 2 — changesStayWithinReach (contract test, passed at once: the planner was right, the client margin was the bug)
- 11 ServerCalls reuses MainThreadCallerCore, so a timed-out task never runs late (core logic already tested)
- 1 auto off: every destructive tool asks Allow/Deny when auto mode is off — client only, compile-verified (CI 50657984717); checklist P1b
- 3 container spills: UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS on terrain, fill, paste and restore — client only, compile-verified; checklist P11
- 4 natural-only terrain work: columns with player-made blocks, placed leaves or block entities are skipped by sampling, scoring and terraforming — client only, compile-verified; checklist P12
- 6 edits refuse to start while the game is paused, and waits mention F3+P — client only, compile-verified
- 8 find_sites scores off the game thread — compile-verified
- 13 undo restores without adding waterlogging — compile-verified

## Deferred minor items
- 12 undo after a cancel during backup restores captured pieces over later hand changes
- 14 tall-plant halves and wall torches can float at blend edges; snowy grass copied without snow
- 15 entities (paintings, item frames, animals) aren't backed up
- 16 lava treated as ground; basements below the ground layer stay full of earth
- 17 find_sites reports a count of unloaded columns instead of naming chunks
- 18 a block id readStructure rejects fails the job mid-paste after terrain work (undo still works)
- 19 backups are never pruned
