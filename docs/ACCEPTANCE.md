# VCC toolkit acceptance checklist

Run once on Sean's PC with the installed helper. When every line passes, the toolkit is ready for normal Minecraft
development. A pass means these protections worked on this PC. It doesn't prove perfect security.

If something fails: one round of fixes. If that doesn't solve it, stop patching and move to Docker on WSL 2.

| # | Check | How | Covers |
|---|---|---|---|
| 1 | Sandbox self-test passes | `sandbox_selftest` | File isolation (Documents, home folder, .vcc, AppData, other projects, links, junctions), registry, no internet or name lookup while offline, no access to programs on localhost (this includes the VCC mod's bridge), limits, escapes |
| 2 | Allow and Deny work | Sean clicks Deny on a build, then Allow | Approvals, click check at this PC's display scaling |
| 3 | VccHello builds | `gradle_pin`, then `gradle_run` offline | Real build in the sandbox; a backup is made first |
| 4 | Server works | `server_start` test1, Sean joins at localhost:25565, stop, start and join again | Relay, offline server, restart |
| 5 | VCC Fabric mod still works | `vcc_status`, `get_player` and `read_blocks` before the install, and again while joined to test1 | The mod and its Claude connection are unchanged beside the helper |
| 6 | Emergency stop | `emergency_stop` while test1 runs | Everything ends; new jobs are refused until VCC\STOP is deleted |
| 7 | Restore | Change a VccHello file and a block in test1's world, `backup_restore` both | Project and world backups |
| 8 | Clean build | `gradle_run` with `clean: true, internet: true` | Recovery from bad build state |
| 9 | Going back | Point the Claude config at 0.2.2, check it starts, switch forward again | Rollback |

After it passes, security work is limited to concrete vulnerabilities and practical problems.
