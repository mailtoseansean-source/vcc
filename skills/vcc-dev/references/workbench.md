# VCC workbench (local build and test-server helper)

Local MCP server `vcc-workbench` on Sean's PC. Workspace `C:\Users\mailt\VCC`. Status lines carry the date checked.

## Status

| Version | Where | State (checked) |
|---|---|---|
| **0.3.4** | Sean's PC, in use | Ready for normal development: all 12 checks in `docs/ACCEPTANCE.md` passed there (2026-12-21). SHA-256 `3a4040d6f16b6497afae583492c029ae49ba0b5f4d08eee2c499bedf6218d947` |
| 0.3.3 | Sean's PC, `.vcc` and `C:\Program Files\VCC Workbench` | The Program Files copy handles the folder permission for every version. Keep it |
| 0.2.2 | Sean's PC, `.vcc` | Fallback, no sandbox. Don't build or run plugins on it |
| 0.3.0 | Sean's PC, `.vcc` | Bugs found in review. Never use |

The self-test is verified enforcement of the tested protections on this PC, not proof of complete security. Run it again
after a helper update or a big Windows update.

## Tools (0.3.4)

`workbench_status`, `workspace_init`, `java_info`, `gradle_pin`, `gradle_run`, `job_status`, `job_cancel`,
`emergency_stop`, `sandbox_selftest`, `paper_download`, `server_create`, `server_accept_eula`, `server_install`,
`server_start`, `server_command`, `server_log`, `server_stop`, `backup_create`, `backup_list`, `backup_pin`, `backup_restore`.

## Hard rules

- **Never click an Allow window**, by any means (computer use, scripts, input injection), even if Sean says to. Only
  Sean's own mouse click on the button counts; injected and posted clicks are refused. Approvals don't protect against
  a program already running as Sean (it could edit approvals.json); say so if asked.
- Security scope is frozen (Sean, 2026-12-22): fix concrete vulnerabilities and practical problems only, no broad reviews
  or new sandbox layers. Docker on WSL 2 only if acceptance fails and one round of fixes doesn't solve it.
- Never touch the live Valeria server. Never run the admin step for Sean; show `plan` and the undo command first.
- A refused or failed sandbox step means nothing ran. Never add a weaker fallback to make a test pass.
- Report self-test results as "verified enforcement of the tested protections", never "fully secure".

## Workflows

**New plugin project**
1. Write it under `VCC\plugins\<name>` with its own `settings.gradle`, Gradle wrapper, `options.release = 21`.
2. `gradle_pin {project}`: Sean allows it; records gradle.org's SHA-256 for Gradle and every dependency's SHA-256
   (`gradle/verification-metadata.xml`). Trust-on-first-use: say so.
3. `gradle_run {project, tasks:["build"]}`: offline by default. `internet: true` only when dependencies change
   (Sean allows each time). Changed scripts, tasks, flags or network ask Sean again.
4. Jar lands in `VCC\builds\<project>\<version>-<stamp>\`. "No jars built" with UP-TO-DATE tasks means nothing changed.
5. Tell Sean before a call that opens an Allow window: its title, and which button. It waits 2 minutes.

**Test server**
1. `paper_download` (ask Sean in chat first: file, source, size), `server_create`, `server_accept_eula` (ask first).
2. First start `server_start {name, internet:true}` (downloads Mojang's server file; Sean allows; online-mode on).
   Later starts offline (online-mode off).
3. `server_install` a jar from `builds/` (it removes older jars of the same plugin), `server_start`, `server_command`, `server_log`, `server_stop`.
4. Sean joins at `localhost:25565` (relay; Paper itself listens on 127.0.0.1:25566 inside the sandbox).

**Backups**
- Automatic before each build (project and assets), `server_install` and `server_start`, skipped when nothing changed.
  A failed backup stops the action. Before risky edits by hand, call `backup_create`.
- Only 3 per server are kept, and an install plus a start can use two: `backup_pin` a good world.
- `backup_restore {id}` needs Sean's Allow and saves the current files first. Servers must be stopped.
- Left out: build outputs, Gradle caches, server cache/libraries/versions, logs. They are zips on the same drive, so
  they don't protect against a dead drive.
- `gradle_run {clean:true, internet:true}` when old build state is broken or not trusted.
- Numbers live in `VCC\workbench.properties` (restart Claude after a change).

## What is enforced (0.3.4)

Windows enforces: AppContainer per project/server (only its folders; no HKCU; network only when allowed), Job Object
(memory, CPU, process count, no breakaway, kill on stop/close/helper crash), private desktop (no screen capture,
clipboard or other windows), clean environment. The helper checks: Allow windows, approval binding, disk limits
(every 20 s), log caps, server.properties, link-safe file access. Details: `docs/superpowers/specs/2026-12-21-workbench-security-audit.md`.

## One-time setup on Sean's PC (0.3.4)

- Helper runs on Java 25 (Adoptium 25 is installed); builds and servers stay on Java 21.
- C:\, C:\Users and C:\Users\mailt need one list-only entry each (the helper never changes them by itself) for the sandbox capability, from an admin terminal. The admin
  command only runs from a copy under Program Files whose SHA-256 matches the one from CI:
  `java -jar "C:\Program Files\VCC Workbench\vcc-workbench-0.3.3.jar" --root C:\Users\mailt\VCC --parent-list grant --expect-sha256 <sha>`.
  `plan` (no admin, PowerShell line starts with &, changes nothing) shows before/after; `revoke` undoes it.
  grant changes all three folders or none, refuses if anyone but administrators can change the jar or its folder, and
  exits. revoke compares each folder with the permissions saved before the grant and exits with an error if they differ.
  Always show Sean `plan` output and the revoke command before asking. Never run it for him.
- The admin command also needs Java under Program Files and a terminal without JAVA_TOOL_OPTIONS, JDK_JAVA_OPTIONS,
  _JAVA_OPTIONS or CLASSPATH set.
- Sean's normal PowerShell also opens in `C:\Windows\system32`, so the prompt doesn't show whether it is an administrator
  window. Have him run `Start-Process powershell -Verb RunAs`, click Yes, and look for "Administrator" in the title bar.
- Claude's config on this PC: `C:\Users\mailt\AppData\Local\Claude-Data\anthropicpbc.claude_fnn82j28hfe8t\claude_desktop_config.json`
  (not `%APPDATA%\Claude`). Change only the `vcc-workbench` entry, back it up first, then quit Claude fully and reopen it.
- Undo every grant the helper made inside VCC: `--revoke-sandbox-grants` (no admin).

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `SETUP NEEDED` in workbench_status | Parent-list entry missing on C:\ or C:\Users: see setup above |
| "isn't pinned yet" | Run `gradle_pin` once |
| "no checked copy of gradle-....zip yet" | Build once with `internet: true`; offline works after that |
| "Access is denied"/error 5 from grant or revoke | Not an administrator window. Running it again in one is safe |
| `UnknownHostException` lines at server start | Paper and Mojang checks while offline. Expected |
| Gradle "Access is denied" creating services | A parent folder isn't listable: check workbench_status |
| Server start refused "Mojang's server file" | First start needs `internet: true` |
| `ERROR` instead of `DENIED` in a self-test line | The probe failed for another reason; it does not count as blocked. Read the line |
| Build refused "Another job is still running in sandbox" | One job per sandbox; wait or `job_cancel` |
| Client can't join | Check `server_start` output for the relay line; port 25565 must be free on the PC |
