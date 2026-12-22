# Testing and quality control

## Done means all of these

1. It compiles (Gradle build, tests green).
2. The console shows no errors or warnings from it.
3. The mod or plugin loads, checked in the log.
4. It works in Minecraft on the test world, seen in game (screenshots, block reads, chat feedback).
5. Multiplayer behaviour tested where it applies (Paper: a local test server with a second client or bot).
6. Performance checked: no lag spikes, no growing memory, TPS steady under the expected load.
7. Resource pack loads with no missing textures or models.
8. Every error found is fixed. Limits that remain are written down for Sean.

Report each item with its evidence. A compile alone, a finished paste or a tool's "done" never count as "works".

## Test routes

| Route | Use it for | Status (2026-12-20) |
|---|---|---|
| vcc-core unit tests (Gradle, CI, or `scripts/core-test-local.sh`) | Pure logic | works in CI |
| GitHub Actions build | Compile and package | works |
| VCC tools on the test world | Building, terrain, commands, screenshots | works (see below) |
| Local Paper test server | Plugins, joining alone | works: `test1`, Paper 1.21.11 build 133, offline, Sean joins at localhost:25565 (2026-12-21). No second client or bot yet |
| Blockbench render or screenshot | Models | not set up |

## Capability status

Checklist numbers refer to `docs/testing/stage1-checklist.md` in the repo.

| # | Check | Result | Date, mod |
|---|---|---|---|
| 3 | Claude lists the tools | pass: 17 tools after a full Claude app restart | 2026-12-20, 0.2.0 |
| 4 | `vcc_status` | pass | 2026-12-20, 0.1.0 and 0.2.0 |
| 5 | `get_player` | pass: position, facing, inventory returned (not compared with F3) | 2026-12-20, 0.1.0 |
| 6 | `read_blocks` 3x3x3 | pass: 27 air blocks while flying | 2026-12-20, 0.1.0 |
| 9 | `run_command seed` | pass: no prompt, seed returned | 2026-12-20, 0.1.0 |
| 10 | `run_command setblock` | Allow path pass; Deny path not run | 2026-12-20, 0.1.0 |
| 12 | Screenshot with pause menu open | pass: error names class_433 and F3+P | 2026-12-20, 0.2.0 |
| P1 | Auto mode on after update | pass: `autoMode: true` | 2026-12-20, 0.2.0 |
| P2 | `list_schematics` | pass | 2026-12-20, 0.2.0 |
| P3 | `inspect_schematic` | pass: castle size and north gate match the build script | 2026-12-20, 0.2.0 |
| P4 | `find_sites` | ran: top picks on rises with sensible reasons; hill vs lake not compared | 2026-12-20, 0.2.0 |
| P5 | `place_build` | pasted as `op-1`; gate and west slope checked with data; visual check not done | 2026-12-20, 0.2.0 |
| P8 | `inspect_build` | failed twice: Sean moved during the teleports. Retest hands-off | 2026-12-20, 0.2.0 |
| P12 | Skips player-made columns | reported 236 skipped; not checked visually | 2026-12-20, 0.2.0 |

| W1 | Workbench unit tests | pass: 76 tests in CI and locally | 2026-12-20, 268d480 |
| W2 | Workbench jar end to end (cloud, Linux) | pass: real Gradle build on Java 21 with the workspace Gradle home, jar filed in builds/, `-p` and `..` refused, STOP.txt blocks builds, no daemon left, refusal with no Claude ancestor, drive root and missing root refused | 2026-12-20, 6b3ab78 |
| W2b | Security review and probe rerun | 12 findings fixed; remaining limits in the design's isolation section | 2026-12-20, 268d480 |
| W3 | Workbench on Sean's PC | pass with 0.2.1: started from the Claude app, admin and Claude checks passed, picked Java 21 over two 25s, Allow window appeared, Sean allowed, `gradlew.bat build` downloaded Gradle 9.9.4 into `VCC\.gradle-home`, built `mods/hello` in 17 s, jar (class version 65) filed in `builds\hello\0.0.1-<time>`, approval logged | 2026-12-21, e076178 |
| W4 | Workbench 0.3.4 on Sean's PC, all 12 acceptance checks | pass: self-test 24 of 24, offline builds, plugin install and reinstall, joining, VCC mod beside it, restore, permission undo, going back to 0.2.2 (`docs/ACCEPTANCE.md`) | 2026-12-21, 97c1159 |

Not run yet: 7, 8, 10b, 11, 11b, 11c, 13, 14, 15, P6, P7, P9, P10, P1b, P11, P13.
