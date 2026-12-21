# Building, terraforming and inspecting

## Placing a schematic so it looks natural

1. `inspect_schematic`: size, ground layer, gate side, unknown block ids. Unknown ids stop the job: fix the file first.
2. `find_sites` around Sean (or a given area). Read the reasons, not only the score: rise above surroundings,
   cut and fill per column, ground variation, trees, gate over level or falling ground.
3. Tell Sean the pick and why in one or two sentences, then `place_build` with its `x`, `z`, `rotation`, `baseY`.
4. Inspect (below). Fix small things with `fill_box` or `run_command`. If the site itself is wrong, `undo` and take
   the next candidate.
5. Give Sean the operation id.

Rotation turns the gate: with the gate on the north side, rotation 90 puts it on the east side.

## Design rules (sources checked Dec 2026)

- Castles go on raised ground and follow the hill. Real fortresses were rarely built in the middle of a plain
  ([PC Gamer on ampanmdagaba's guide](https://www.pcgamer.com/minecraft-castle-designs/)). On a hill the outer wall
  follows the terrain instead of forming a rectangle
  ([Planet Minecraft castle guide](https://www.planetminecraft.com/blog/a-guide-to-castle-building-part-1/)).
- Build with the land: no box castles carved out of a hillside
  ([Planet Minecraft portfolio](https://www.planetminecraft.com/project/castle-portfolio/)). `place_build` keeps the
  base high so it fills more than it cuts.
- Organic shapes never run straight for more than seven blocks
  ([Minecraft.net terraforming tips](https://www.minecraft.net/en-us/article/tutorial--tips-for-landscaping-and-terraforming)).
- Terrain is at least two blocks deep so holes don't show hollows (same article).
- Ease heights with slopes and gradients (coarse dirt, gravel, stone) instead of sudden steps
  ([mc-mod.net on hiding seams](https://www.mc-mod.net/how-to-hide-seams-in-a-large-scale-terraform-project/)).
- A gate on a hill gets a deliberate approach road
  ([minecraft.how castle guide](https://minecraft.how/blog/post/minecraft-castle-medieval-building-guide)).

## Inspecting a build

Visual pass first, data pass for what pictures can't settle.

**Visual pass.** `inspect_build {"op": id}` gives four corner shots and one from above. It teleports the player, so
ask Sean to keep his hands off the controls and make sure the game isn't paused. Add `take_screenshot` with `pose`
for ground-level views of the gate and the steepest side. Look for:

| Problem | Where it shows |
|---|---|
| Floating blocks under walls, floating leaves or half trees | corner shots, edges of the cleared ring |
| Sheer cut faces, tall bare dirt faces | the side where the ground falls away |
| Straight terrain edges longer than 7 blocks | top-down shot |
| Gate opening into a slope or buried | ground-level shot at the gate |
| Water or lava against walls | top-down shot |

**Data pass.** Small reads, drawn with `scripts/view_blocks.py`:

- `get_heightmap` with `z1 = z2` (one row) or `x1 = x2` (one column) through the gate and across the steepest side.
  The profile shows each column's step. Steps of 3 or more in a row are worth a screenshot.
- `read_blocks` one block thick (`z1 = z2`) down the slope: shows overhangs, hollows and dirt faces.
- `read_blocks` about 7x5x5 around the gate: door halves, threshold and the ground outside.

Save the JSON result to a file in the workspace, then run `python3 -I scripts/view_blocks.py result.json`.

## Fixing

- Fill a dip or soften a step: `fill_box` with `minecraft:dirt`, then a one-high `fill_box` of `minecraft:grass_block`
  on top. Keep each fix box small and irregular in outline so new straight edges don't appear.
- Remove leftover leaves or logs: `fill_box` with `minecraft:air` on exactly their blocks (read them first).
- Every fix is its own op. List the ids for Sean.

## Large excavations (128x128 dungeons)

Not tested yet (testing.md, P9). Plan before digging:

1. `get_heightmap` and thin `read_blocks` slices around the volume: find caves, water and lava within a few blocks of
   the walls. `fill_box` doesn't update neighbours, so water won't flood at once, but it will when a block next to it
   changes.
2. Check the ceiling thickness under any surface build.
3. Dig in slices (a few layers per `fill_box`) so each op stays undoable and small, and `job_status` between them.
4. Light the space so mobs don't spawn.

## Worked example (2026-12-20)

`vcc_test_castle` (31x24x27, gate north) placed with op `op-1` at x -299, z 1046, baseY 103, rotation 90 (gate east).
`find_sites` picked a rise 7 above its surroundings. `place_build` raised 6,716 blocks (max 16), cut 102, and skipped 236
village columns. Data pass: the gate opened onto the plinth, a gravel path and a one-block step down. The west side fell
22 blocks over 10 columns with two bare dirt faces 3 to 4 high, solid with no overhangs. The visual pass was blocked:
pause menu, and Sean moving during `inspect_build`.
