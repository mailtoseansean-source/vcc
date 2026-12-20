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
| Never run as administrator | At startup the helper checks its own token (`whoami /groups` shows the High Mandatory Level SID S-1-16-12288 when elevated) and exits if elevated | 1 |
| Authenticated local connection | stdio only: no port, so no other program can connect to a running helper. Startup also checks that the parent process is the Claude app and refuses otherwise unless `--allow-any-parent` is given for tests | 1 |
| No secrets in logs | Log writer redacts token, password, key, secret and Authorization values, GitHub token shapes and long base64 strings before writing | 1 |
| Emergency stop | `emergency_stop` tool, plus a `STOP` file in the workspace root that Sean can create (desktop shortcut). Kills every job and server process tree; refuses new jobs until Sean deletes the file | 1 |
| Time limits | Every job has a wall-clock limit (builds 20 min, commands 5 min, servers until stopped); the whole process tree is killed when it runs out | 1 |
| Memory limits | Java processes get `-Xmx` (servers) and `org.gradle.jvmargs` heap limits | 1 |
| Hard CPU and memory caps | Windows Job Objects (per-job CPU rate and memory ceiling, kill-on-close). Needs native calls (JNA library) | 3, ask first |
| Approval for unfamiliar or changed build scripts | The helper hashes each project's build files (`*.gradle*`, `gradle.properties`, `gradle/wrapper/*`, `gradlew*`, `buildSrc/**`, `gradle/*.toml`). First run or any change opens Allow/Deny listing the files. Approved hashes are stored per project | 1 |
| Approval for new dependencies | Gradle dependency verification metadata or lock files; a change asks first | 2 |
| Approval for downloaded programs | Downloads are hashed; a jar runs only after Sean allowed that exact hash. Paper jars are checked against PaperMC's published SHA-256 | 2 |
| Stable jars kept | CI: only `vcc-stage1` updates `dev`; branches publish `build-<branch>`; stable versions get their own tag (`v0.2.0`) and are never replaced. Local: built jars copied to `builds/<project>/<version>-<time>/`, never overwritten | 1 (CI), 2 (tag, ask) |
| Organized outputs | After each build: jars to `builds/<project>/<version>-<time>/`, test reports to `test-results/<project>/<time>/`, the job log beside them | 1 |
| Test servers can't reach Valeria | `server-ip=127.0.0.1`, no proxy or BungeeCord/Velocity forwarding, RCON and query off, plugins only from the workspace. `server_check` reports listening addresses and scans configs for any non-local host | 2 |
| Never weaken Windows security | `request_command` refuses, even after Allow, commands that change Defender, firewall, UAC, execution policy, boot settings or HKLM | 1 |
| Real process isolation | See "Isolation limits" | 3 |

## Isolation limits (stated plainly)

Without administrator rights, Windows gives no full sandbox to a normal program: nothing in stages 1 and 2 stops a
build script from reading files or using the network as Sean's user account. What is possible:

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
