# VCC workbench: local build and test helper (design)

Status: approved by Sean 2026-12-20 with the additions in "Security additions". Built in stages.

## Why

Claude works from a cloud session that can't run commands on Sean's PC. Sean wants local compiling and testing first
(GitHub Actions as backup), a local Paper 1.21.11 test server, and every 1.21.11 project pinned to Java 21. His
security rules: local connections restricted, operation logs, ask before installs or system-level changes.

## Approaches

| | Approach | Trade-off |
|---|---|---|
| A | Restricted helper: a fixed list of jobs inside the VCC folder | Safe and logged; new kinds of jobs need an update |
| B | Open shell: any command inside the VCC folder | Flexible; one bad command (or injected instruction) can do anything Sean can |
| C | Claude Code on the PC | Separate sessions, not connected to this chat |

**Picked: A, plus ask-first for anything off the list** (Sean, 2026-12-20). Listed jobs run on their own; any other
command opens an Allow/Deny window on Sean's PC showing the exact command. Everything is logged.

## Goals

- Claude can build and test Gradle projects on the PC, with Java 21, and read the results.
- Claude can run a local Paper test server: start, stop, send console commands, read the log.
- Claude can create the workspace layout and check the Java setup.
- Anything outside the list waits for Sean's click.

## Non-goals

- No general shell. No access outside the workspace folder.
- No network listener: the helper talks only to the Claude app over stdin and stdout.
- No pushing to GitHub from the PC (Claude pushes from the cloud).

## Anti-goals (failure even if it works)

- A command runs that Sean didn't approve and that isn't on the list.
- A file outside the workspace changes.
- A build silently uses Java 25.
- A test server touches Valeria.

## Design

### Shape

New module `vcc-workbench` in the VCC repo: plain Java 21, reuses `vcc-core`'s MCP protocol, tool registry and
operation log. One runnable jar with Gson inside. The Claude app starts it as a local connector:

```json
"vcc-workbench": {
  "command": "C:\\Program Files\\Eclipse Adoptium\\jdk-21.0.13.10002-hotspot\\bin\\java.exe",
  "args": ["-jar", "C:\\Users\\mailt\\.vcc\\vcc-workbench.jar", "--root", "C:\\Users\\mailt\\VCC"]
}
```

### Workspace layout (`workspace_init`)

```
VCC/
  plugins/        Paper plugin projects
  mods/           Fabric mod projects
  source/         the VCC toolkit repo and other cloned repos
  models/         Blockbench files
  textures/
  resourcepacks/
  schematics/
  test-servers/   one folder per Paper test server
  downloads/      server jars and other downloads, kept for reuse
  backups/
  docs/
  logs/           the helper's own logs
```

### Tools

| Tool | What it does | Asks Sean? |
|---|---|---|
| `workbench_status` | Root folder, Java 21 path, projects found, servers running, recent jobs | no |
| `workspace_init` | Creates the folders above (never deletes or overwrites) | no |
| `java_info` | Installed JDKs, `java -version` for the Java 21 the helper uses | no |
| `gradle_run` | `gradlew.bat <tasks>` in a project folder, with `JAVA_HOME` set to Java 21 | no |
| `job_status` | Waits up to 45 s for a running job; returns progress and the log tail | no |
| `job_cancel` | Stops a running job | no |
| `git_run` | `clone`, `pull`, `fetch`, `status`, `log`, `checkout` in `source/`, only for `github.com/mailtoseansean-source/*` | no |
| `download_file` | Downloads an https file into `downloads/` | yes: shows the address, file name and size |
| `server_create` | Makes `test-servers/<name>` with a jar from `downloads/` and a starter `server.properties` | no |
| `server_accept_eula` | Writes `eula=true` | yes: shows the EULA link; Sean accepts |
| `server_start` / `server_stop` | Starts with Java 21 (`--nogui`), stops with `stop`, kills after a timeout | no |
| `server_command` | Sends one console command, returns the new log lines | no |
| `server_log` | Tail of `logs/latest.log` | no |
| `copy_into_server` | Copies a built jar from a project's `build/libs` into a test server's `plugins/` | no |
| `request_command` | Any other command, in a folder inside the root | yes: shows the exact command and folder |

### Rules inside the helper

- Every path is resolved under the root and checked after resolving links. Absolute paths, `..` and paths that leave
  the root are refused.
- Commands run as argument lists (`ProcessBuilder`), never through a shell, except `request_command` after Sean's Allow.
- Gradle tasks match `[A-Za-z0-9:_-]+`; flags come from a short list (`--stacktrace`, `--info`, `--offline`,
  `--console=plain`, `--no-daemon`, `--refresh-dependencies`).
- Long jobs run in the background. A call returns within about 50 s with a job id when still running.
- Output returned to Claude is capped (log tail); the full output goes to `logs/jobs/<id>.log`.
- Every call, Allow and Deny goes to `logs/workbench-YYYY-MM-DD.jsonl`.
- Allow/Deny window: always on top, plain words, Deny is the default, closes as Deny after 2 minutes.
- Java 21: from `--java21`, else the newest `jdk-21*` under `C:\Program Files\Eclipse Adoptium`. If none is found, the
  tools that need Java refuse with a message instead of falling back to another Java.
- Test servers bind to `127.0.0.1` by default (`server-ip` in the starter `server.properties`).

### Build and release

- CI builds the workbench jar with the rest.
- CI change (needed before any push): only `vcc-stage1` publishes the `dev` release. Other branches publish to a
  pre-release named `build-<branch>`, so development builds never replace the jar Sean runs.

### Testing

- Unit tests (TDD): path checks, task and flag validation, git URL check, Java 21 discovery, the job runner, log
  writing, the stdio loop answering `initialize`, `tools/list` and `tools/call`.
- Approval logic tested with a fake dialog; the real window is checked on Sean's PC.
- On the PC, in order: `workbench_status`, `workspace_init`, `java_info`, a Gradle build of the toolkit repo,
  a Paper server start, a console command, a log read, stop. Each result recorded in the skill.

## Security additions (Sean, 2026-12-20)

| Requirement | How | Stage |
|---|---|---|
| Never run as administrator | At startup the helper runs `%SystemRoot%\System32\whoami.exe /groups` and continues only on exit 0 with the Medium (S-1-16-8192) or Low SID present and no High or System SID. Anything else counts as elevated (fails closed) | 1 |
| Local connection limited to the launching program | stdio only: no port, so no other program can talk to a running helper. Startup also requires an ancestor process whose name contains `claude` (a name check, not authentication: any program with that name passes) unless `--allow-any-parent` is given for tests | 1 |
| No secrets in logs | Log writer redacts token, password, key, secret and Authorization values, GitHub token shapes and long base64 strings before writing | 1 |
| Emergency stop | `emergency_stop` tool, plus a `STOP` or `STOP.<anything>` file (e.g. `STOP.txt`) in the workspace root. Kills every job's process tree within about 2 s; refuses new jobs until Sean deletes the file. Requests run in parallel, so the stop isn't stuck behind a build or an open Allow window. Children that detached from a tree can survive until stage 3 | 1 |
| Time limits | Every job has a wall-clock limit (builds 20 min, commands 5 min, servers until stopped); the whole process tree is killed when it runs out | 1 |
| Memory limits | Gradle `-Xmx3g`; every other JVM a build starts gets `JAVA_TOOL_OPTIONS=-Xmx2g` as a default (a build script can raise it); servers get `-Xmx`. Hard caps are stage 3 | 1 |
| Hard CPU and memory caps | Windows Job Objects (per-job CPU rate and memory ceiling, kill-on-close). Needs native calls (JNA library) | 3, ask first |
| Approval for unfamiliar or changed build scripts | The helper hashes, in any letter case: build and settings scripts, `*.kts`/`*.groovy`/`*.toml`/`*.bat`/`*.cmd`/`*.sh`/`*.ps1` anywhere outside build output and code `src` folders, everything under `gradle/`, `gradlew`, `gradle.properties`, all of `buildSrc` and of included builds (folders with their own settings file), and the workspace Gradle home's `init.d`, `init.gradle*` and `gradle.properties`. First run or any change opens Allow/Deny with the changed files and their first lines. The hash is taken again after Allow; a change in between refuses the build. Projects need their own settings file (else Gradle searches parent folders). Task names can't be options. Not covered: project code and tests (they run as part of the build), `apply from:` URLs, `-SNAPSHOT` and `+` dependency versions (stage 2) | 1 |
| Approval for new dependencies | Gradle dependency verification metadata or lock files; a change asks first | 2 |
| Approval for downloaded programs | Downloads are hashed; a jar runs only after Sean allowed that exact hash. Paper jars are checked against PaperMC's published SHA-256 | 2 |
| Stable jars kept | CI: only `vcc-stage1` updates `dev`; branches publish `build-<branch>`; stable versions get their own tag (`v0.2.0`) and are never replaced. Local: built jars copied to `builds/<project>/<version>-<time>/`, never overwritten | 1 (CI), 2 (tag, ask) |
| Organized outputs | After each successful build: jars written during that build to `builds/<project>/<version>-<time>/`, test reports to `test-results/<project>/<time>/`. Never overwritten. Builds use `GRADLE_USER_HOME=VCC\.gradle-home`, so caches stay in the workspace | 1 |
| Test servers can't reach Valeria | `server-ip=127.0.0.1`, no proxy or BungeeCord/Velocity forwarding, RCON and query off, plugins only from the workspace. `server_check` reports listening addresses and scans configs for any non-local host | 2 |
| Output limits | Lines cut at 4,096 characters, each job log capped at 50 MB (the rest is read and dropped), tails read from the end of the file and capped at 8,000 characters | 1 |
| Windows path tricks | Refused: absolute, drive-relative, UNC and device paths, names ending in a dot or space, `:` (streams), device names (CON, NUL, COM1...), 8.3 short names; links and junctions are never followed out of the workspace or a project | 1 |
| Never weaken Windows security | `request_command` refuses, even after Allow, commands that change Defender, firewall, UAC, execution policy, boot settings or HKLM | 1 |
| Real process isolation | See "Isolation limits" | 3 |

## Isolation limits (stated plainly)

Without administrator rights, Windows gives no full sandbox to a normal program: nothing in stages 1 and 2 stops a
build script from reading files or using the network as Sean's user account. What is possible:

- Process trees: jobs are killed as trees built from parent process IDs. A child that detached (its parent exited first) can
  survive a cancel, time limit or stop, and a hard kill of the helper itself skips its cleanup. Job Objects in stage 3
  close both gaps.
- Stage 1 and 2: confinement by design (only listed jobs, paths checked, approval for changed build scripts and
  unknown programs, time and heap limits, kill trees). This is policy enforcement, not a sandbox.
- Stage 3, write confinement (to test, then ask): run jobs at Windows' Low integrity level. A Low process can't write
  to normal user files even when their permissions allow it. Needs the workspace and the Gradle cache labeled Low,
  which Gradle and Paper may not tolerate. Reads and network stay open.
- Stage 3, resource caps: Job Objects for hard CPU and memory ceilings.
- Full isolation (reads and network too) needs Windows Sandbox (Pro edition, admin to enable), a separate Windows
  account (admin to create) or AppContainer native code. Not planned; each would be Sean's call.

- Approvals are stored outside the workspace (`~\.vcc\workbench\approvals.json`), and job logs are redacted
  line by line before they reach the disk. A build that Sean already allowed still runs as his account, so until
  stage 3 it could edit that file or the logs. The approval step protects against unexpected scripts, not against a
  script Sean has allowed.

The skill and every status report say "not sandboxed" until stage 3 is verified on the PC.

## Left to the builder

- Class layout inside the module, starter `server.properties` values beyond `server-ip`, `online-mode`, `motd`.
- Exact log tail length and timeouts.

## Stages

1. Core: stdio server, admin and parent checks, workspace paths, logging with redaction, emergency stop, approvals,
   build-script hashing, `workbench_status`, `workspace_init`, `java_info`, `gradle_run`, jobs, output organizing,
   CI release protection.
2. Test servers and downloads: `download_file` with hashes, `server_*`, EULA, `server_check`, `git_run`,
   `copy_into_server`, `request_command` with the security blocklist, dependency approval.
3. OS containment: Low integrity runs and Job Objects, tested on the PC, each asked first.

## Stage 2 (0.2.2): local Paper test servers

Tools: paper_download, server_create, server_accept_eula, server_install, server_start, server_command, server_log, server_stop.

- Paper comes only from PaperMC's download service (fill.papermc.io, files on fill-data.papermc.io, no redirects followed), newest STABLE build. Sean allows the exact file name, build, size, address and SHA-256 in the Allow window. The file is written as `.part`, checked for size and SHA-256, and only then renamed; a mismatch deletes it.
- Servers live in `VCC\test-servers\<name>`, created with server-ip 127.0.0.1, RCON and query off, online-mode on. Before every start the workbench refuses a server whose server-ip isn't 127.0.0.1/localhost, or with RCON, query, Velocity forwarding or BungeeCord forwarding on.
- The Minecraft EULA is accepted only through Sean's Allow window (links https://aka.ms/MinecraftEULA).
- One server at a time, Java 21 only, heap 1024–6144 MB (default 2048), 6 h limit, killed by job_cancel and the emergency stop. Console commands are one line of at most 256 characters.
- Only jars already filed under `builds/` can be copied into a server's plugins folder.

Limits, stated plainly: binding to 127.0.0.1 stops other computers from joining, but a plugin running on the test server runs as Sean's account and could still open its own outbound connections. Plugins only come from Sean's own builds folder; outbound blocking needs stage 3 (or a Windows Firewall rule, which is a system change and needs Sean's OK).

### Stage 2 verified on Sean's PC (2026-12-21)

paper-1.21.11-133.jar (52.3 MB, SHA-256 2b1e11c0...5e8db1) downloaded after Allow; test1 created; EULA accepted in the Allow window; examples/vcc-hello built in 20 s, installed, loaded ("VccHello 0.1.0 enabled on 1.21.11"), /vcchello answered, TPS 19.9, no errors or plugin warnings, stopped cleanly with all worlds saved.

Found during the run: on first start Paper's own launcher downloads Mojang's official server jar (mojang_1.21.11.jar), and the server contacts Mojang's login services. This happens outside the Allow window. Both are Mojang's official hosts and online-mode needs them, but it shows the server process reaches the internet; stage 3 must cover it.

## Stage 3 (0.3.0): Windows sandbox

The helper runs on Java 25 (Foreign Function & Memory API, no new library). Builds and servers still run on Java 21.

### Enforced by Windows (real enforcement)

| What | How |
|---|---|
| Hard memory cap for the whole job (every process together) | Job Object JobMemoryLimit. Builds 6144 MB; servers heap + 1536 MB |
| Hard CPU cap | Job Object CPU rate control, HARD_CAP. Builds and servers 75 % |
| Process count | Job Object ActiveProcessLimit. Builds 32, servers 16 |
| No escape from the job | No BREAKAWAY_OK or SILENT_BREAKAWAY_OK; a CREATE_BREAKAWAY_FROM_JOB attempt is refused (probe) |
| Stop/emergency stop/time limit end everything | TerminateJobObject; KILL_ON_JOB_CLOSE also ends leftovers when the main process exits or the helper dies |
| No run before limits | Limits set and read back; process created SUSPENDED, assigned, checked with IsProcessInJob, then resumed. Any failure ends it |
| Files: only granted folders | AppContainer per project or server (vcc.build.<area>.<name>, vcc.server.<name>), granted with icacls: its own folder, the Gradle cache (builds), its own home/tmp under VCC\sandboxes, read-only Java |
| Parent folders: names only | Shared capability "vccworkbenchparentlist" may list names (RD,RA,X,S, not inherited) in each parent of a granted folder, because Java's toRealPath needs it. It can't open files there. C:\ and C:\Users need a one-time admin grant |
| Registry | AppContainer: no access to the user's HKCU keys (probe) |
| Environment | Rebuilt from an allowlist (system values, the job's own, sandbox home/tmp). No user name, tokens or user PATH |
| Network | Offline by default: no capability, no DNS, no connections (probe). Builds get internetClient (Gradle needs Maven). Servers get it only when Sean allows it for one session in an Allow window; online-mode follows it |
| Fail closed | A launch that can't apply any of the above throws; nothing starts. If the sandbox can't load, every job is refused |

### Still permission checks (helper rules, not Windows enforcement)

Allow windows, build-script fingerprints, task and flag allowlists, server.properties checks (127.0.0.1, RCON, query, proxy forwarding), plugins only from builds/, console command length.

### Known limits

- Builds have outbound internet (Gradle needs Maven). A malicious build script can't read Sean's files, but can send what it can read (its project and the shared Gradle cache) anywhere.
- The Gradle cache (VCC\.gradle-home) is shared by every build, so one project's build could tamper with cached artifacts used by another.
- Grants persist on the granted folders until removed; the AppContainer profiles stay registered.
- Joining a sandboxed test server from Sean's Minecraft client does not work: Windows blocks loopback connections into an AppContainer, and a LoopbackExempt entry did not change that in testing. Server testing is console-only for now.
- Parent-folder listing reveals names (not contents) in C:\, C:\Users, Sean's home folder and VCC.

### Verified

GitHub windows-2025 runner: 19 probes (blocked: Documents write, home file read, credential-style folder, other project, AppData, environment, HKCU, offline network, memory, CPU, process count, breakaway, detached child after stop and after main exit; controls: own folder write, internet when allowed; fail closed), a Gradle build, and a Paper 1.21.11 server online then offline, all inside the sandbox. Not yet verified on Sean's PC.

## Backups, restore and clean builds (0.3.2, approved by Sean 2026-12-22)

- Zips in VCC\backups, one set per project, per test server, and one for assets (models, textures, resourcepacks, schematics, docs).
  Made before builds, server_install and server_start while the sandbox is reserved, or by backup_create. Skipped if names, sizes and times are unchanged.
- Kept: 5 per project (and assets), 3 per server, 20 GB in all, plus pinned ones. Over the cap the oldest unpinned go first, never another folder's only backup;
  if it still doesn't fit, the new backup and the action that wanted it are refused.
- Restore: Allow, checksum check, safety backup, unpack inside the target, swap by renames, journal in backups\. A restore cut short is undone at the next start.
- gradle_run clean: deletes module build/.gradle/.kotlin folders, the project's Gradle home and its sandbox home and temp, after the Allow. Needs internet.
- Settings in VCC\workbench.properties: backup.projects, backup.servers, backup.cap.gb, disk.floor.gb (10).
