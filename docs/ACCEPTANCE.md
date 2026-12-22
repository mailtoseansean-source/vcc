# VCC toolkit acceptance checklist

Run once on Sean's PC with the installed helper. When every line passes, the toolkit is ready for normal Minecraft
development. A pass means these protections worked on this PC. It doesn't prove perfect security.

If something fails: one round of fixes. If that doesn't solve it, stop patching and move to Docker on WSL 2.

| # | Check | How | Covers |
|---|---|---|---|
| 1 | Sandbox self-test passes | `sandbox_selftest` | File isolation (Documents, home folder, .vcc, AppData, other projects, links, junctions), registry, no internet or name lookup while offline, no access to programs on localhost (this includes the VCC mod's bridge), limits, escapes |
| 2 | Allow and Deny work | Sean clicks Deny on a build, then Allow | Approvals, click check at this PC's display scaling |
| 3 | VccHello builds | `gradle_pin`, then `gradle_run` offline | Real build in the sandbox; a backup is made first |
| 4 | Plugin install | `server_install` VccHello on test1, `server_start`, check the log for the plugin's enable line and no errors, run its command | A real plugin loads and works |
| 5 | Edit, rebuild, reinstall | Change VccHello's message and version, `gradle_run`, `server_stop`, `server_install`, `server_start`, run its command | The new version runs, the old jar is gone, the plugin's data folder is kept |
| 6 | Server works | Sean joins test1 at localhost:25565, stop, start and join again | Relay, offline server, restart |
| 7 | VCC Fabric mod still works | `vcc_status`, `get_player` and `read_blocks` before the install, and again while joined to test1 | The mod and its Claude connection are unchanged beside the helper |
| 8 | Emergency stop | `emergency_stop` while test1 runs | Everything ends; new jobs are refused until VCC\STOP is deleted |
| 9 | Restore | Change a VccHello file and a block in test1's world, `backup_restore` both | Project and world backups |
| 10 | Clean build | `gradle_run` with `clean: true, internet: true` | Recovery from bad build state |
| 11 | Permission rollback | Save the `plan` output before the grant. After the other checks: run the undo command (must say "matches the original" for all three folders), run `plan` again and compare its "now" lines with the saved ones, check that `workbench_status` says SETUP NEEDED and a build is refused, then grant again | The undo works and the helper fails closed without the permission |
| 12 | Going back | Point the Claude config at 0.2.2, check it starts, switch forward again | Rollback |

Sean runs both administrator commands himself, and each one needs his approval at that moment.

After it passes, security work is limited to concrete vulnerabilities and practical problems.

## Result on Sean's PC, 2026-12-21: all 12 passed

| # | Version | Note |
|---|---|---|
| 1 | 0.3.4 | 24 of 24, run twice. 0.3.3 failed the memory check: Java reserves 512 MB at start on a 32 GB PC, so the probe never ran |
| 3, 5, 9 (project), 10 | 0.3.4 | 0.3.3 failed the second, offline build: Gradle deletes its zip after unpacking |
| 2, 4, 6, 7, 8, 9 (world) | 0.3.3 | Not all repeated on 0.3.4. Allow clicks, plugin install, server start and restore were used again on it; joining, the mod, Deny and emergency stop were not. The code for those didn't change |
| 11 | 0.3.3 admin copy, 0.3.4 helper | Undo matched the saved originals and the `plan` output from before the first grant. Build and server start were refused without the permission |
| 12 | 0.2.2 and back | |

Both failures were fixed in 0.3.4, the one allowed round of fixes. No Docker move needed.
