# Environment

Checked 2026-12-20 with folder listings and tool calls. Claude had no shell on the PC, so versions marked
"Sean's list" were not run by Claude.

## Sean's PC

- Windows 11 x64, device name `sean`, home folder `C:\Users\mailt`.
- Minecraft Java 1.21.11 with Fabric, launched from the Modrinth app. Profile `Mini_Parrallax`:
  `C:\Users\mailt\AppData\Roaming\ModrinthApp\profiles\Mini_Parrallax` (mods, schematics, saves, config, logs,
  crash-reports, resourcepacks, datapacks, screenshots). Easy NPC is installed in this profile.
- The game runs on the Modrinth app's own Zulu JRE 21.0.9 (`javaw.exe`), not on the installed JDKs.
- Checked in Sean's PowerShell on 2026-12-20:
  - `java -version`: Temurin 21.0.13.1 (first `java` on PATH). `JAVA_HOME` is empty.
  - Also on PATH, after it: Temurin 25.0.5 (`C:\Program Files\Eclipse Adoptium`) and Oracle Java 25
    (`C:\Program Files\Common Files\Oracle\Java\javapath`). Still pin 21 in every project with a Gradle toolchain,
    so a PATH change can't switch it.
  - Node 22.24.0, npm 10.9.9 (use `npm.cmd` in PowerShell), Git 2.56.1.
  - Global Gradle 9.9.4, launcher JVM Temurin 21, no daemon JVM criteria set. Projects still use their own wrapper.
- `~\.gradle` held only `native` and `notifications`, so no project had been built on the PC yet.
- Git with Git Bash, VS Code (`AppData\Local\Programs\Microsoft VS Code`), Blockbench
  (`AppData\Local\Programs\Blockbench`, plugins in `AppData\Roaming\Blockbench\plugins`).
- VCC workspace: `C:\Users\mailt\VCC` (outside OneDrive on purpose: OneDrive locks and syncs build files and
  server worlds). Folders: plugins, mods, source, models, textures, resourcepacks, schematics, test-servers,
  downloads, backups, docs, logs, each with a README.txt. Connected to the chat's folder bridge 2026-12-20.
  Two empty leftover `VCC` folders sit in OneDrive and Documents; ignore them.
- `~\.vcc` holds the VCC bridge files (`bridge.json`, token, `vcc-bridge.jar`, config snippet).

## What Claude can reach

| Route | Status (2026-12-20) | Notes |
|---|---|---|
| VCC mod tools | works | Local MCP server `vcc` in the Claude desktop app. 17 tools with mod 0.2.0 |
| Folder bridge (`device_list_dir`, `device_stage_files`, `device_commit_files`) | works | Per-folder approval by Sean. Granted: the profile `schematics` folder. Other folders list names only |
| Shell on the PC (`device_bash`) | not available | Appeared once in a session, then dropped. A restart and "Add folder" didn't bring it back |
| VCC workbench (local connector) | works (0.3.4, `C:\Users\mailt\.vcc\vcc-workbench-0.3.4.jar`, 2026-12-21) | Sandboxed builds, local Paper servers and backups. See workbench.md. Started by the Claude config entry `vcc-workbench` with Temurin 25; builds and servers use Temurin 21 |
| Computer use | asked, not yet approved | Tiers: Blockbench full, Modrinth App full, VS Code click-only, File Explorer click-only. The Minecraft window (`javaw`) can't be granted |
| Built-in browser | reachable | Docs, research, downloads (each download needs Sean's yes) |
| GitHub `mailtoseansean-source/vcc` | public, read | Pushing needs `add_repo` with `access: push`. CI builds the jars |
| Cloud workspace | works | Python, schematic files, plain-Java core tests. Could not reach Maven, Mojang or Fabric downloads in Dec 2026 |

Computer use can't type into terminals or VS Code. Shell commands need a shell route, or Sean runs them.

## Reconnecting

- **New VCC tools missing after a mod update.** The Claude app reads the tool list when it starts. Order: Minecraft
  running in a world, then fully quit Claude from the system tray (Quit), then reopen it. Then `RefreshMcpTools`.
  `get_device_info` shows the `vcc` server's state.
- **Game paused.** `screen: class_433` is the pause menu. Sean presses F3+P once (stops pause on lost focus), then Esc.
- **Computer use prompt.** Sean answers it in the Claude desktop app on the PC itself.
- **Schematics.** `list_schematics` reads `<profile>\schematics`, `config\worldedit\schematics` and
  `config\vcc\schematics`. To add a file, get folder access to `<profile>\schematics` and write it with
  `device_commit_files` from `/mnt/user-data/outputs/`.
