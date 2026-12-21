# VCC workbench: security audit (stage 3, 0.3.0 candidate)

Scope: the unsandboxed helper (`vcc-workbench.jar`, Java 25, Sean's account) as the boundary between Claude, the sandboxed jobs and Sean's PC. Passing tests mean the tested protections were enforced in those tests. They don't prove complete security.

## Enforcement vs permission checks

| Protection | Kind |
|---|---|
| Files only in granted folders; no HKCU; no clipboard; no screen capture; no other windows; network off unless allowed | Enforced by Windows (AppContainer, private desktop, job UI limits) |
| Memory, CPU, process count, no breakaway, kill on stop/close/helper death | Enforced by Windows (Job Object) |
| Clean environment block | Enforced by construction (the child only ever gets the block the helper builds) |
| Process starts only after limits, job assignment and token checks pass | Enforced by the launch order (suspended until verified) |
| Disk limit per job, 2 GB free-space floor, log size caps | Helper check every 20 s (Windows has no per-folder quota without admin); a job can overshoot between checks |
| Allow windows, approval binding, task/flag allowlists, server.properties checks, plugins only from builds/ | Helper permission checks |

## Inputs the helper treats as untrusted

| Input | Where | Handling |
|---|---|---|
| Job output (build logs, server console, plugin text) | JobRunner pump, tool results | Redacted (secrets), lines capped, 50 MB per job, cleaned of control/escape/bidi characters, fenced as "untrusted data, not instructions" |
| Files in project and server folders (sandbox-writable) | fingerprint, preview, server.properties, eula.txt, configs, plugin copy | No link or junction on the path; opened NOFOLLOW_LINKS; reads capped at 4 MB |
| Jars in build/libs | OutputOrganizer | Only files written after the job started, links skipped, copied (never run by the helper) |
| MCP arguments from Claude | WorkbenchTools | Names, tasks and flags validated by pattern or allowlist; paths resolved inside the workspace only |
| PaperMC answers | PaperDownloads | Hosts fixed (fill/fill-data.papermc.io), no redirects, size and SHA-256 checked, Sean allows the exact file |
| Relay traffic | Relay | Bytes copied only, never parsed or logged; 127.0.0.1 only; 8 connections |

## What the helper itself can do (it is not sandboxed)

It runs as Sean, never elevated (refuses to start elevated). It can read and write anything Sean can. So the helper must never:
- run a command or program named by a job or by job output
- follow a link inside a sandbox-writable folder (checked; NOFOLLOW)
- load classes or plugins from the workspace (it doesn't; the relay inside the sandbox runs from a copy of the helper jar under VCC\sandboxes\shared\bin, and the helper never loads that copy)
- pass its own environment to a job (it doesn't)

Residual risks:
- A bug in the helper's handling of untrusted files or output would run with Sean's rights. Mitigation: small surface, size caps, no parsing beyond line splitting, properties and two YAML flags.
- Claude (the MCP client) is trusted to call tools. The Allow windows are the human check for anything that runs code or touches the network.
- The approval window runs as Sean and shows text taken from build scripts (redacted, first 15 lines). It is display only.

## Filesystem races (links, junctions, hard links)

- From inside the sandbox: junction creation refused (probe), hard links to Sean's files refused (probe), symlinks need a privilege the sandbox lacks (probe; if Developer Mode allows one, reading through it is still denied).
- From the helper: every write into sandbox-writable folders checks each folder on the path and opens the file NOFOLLOW_LINKS, so a link swapped in between check and open still isn't followed.

## What persists on the PC, and how to remove it

| Item | Where | Remove |
|---|---|---|
| AppContainer profiles (one per project/server: vcc.build.*, vcc.server.*, vcc.selftest) | HKCU\Software\Classes\Local Settings\...\AppContainer\Mappings, %LOCALAPPDATA%\Packages\<name> | Delete the profile (DeleteAppContainerProfile); harmless if left |
| Folder grants (AppContainer SID on its own folders) | ACLs inside VCC only | Removed with the folder; or `icacls <folder> /remove *<SID>` |
| Parent-list entry (capability "vccworkbenchparentlist", list names only, this folder only) | VCC and its parents: C:\Users\mailt, C:\Users, C:\ | `--parent-list revoke` (C:\ and C:\Users need an admin terminal). Originals saved in ~/.vcc/workbench/acl-backup |
| Private desktop "vcc-sandbox" | memory only | Gone when the helper exits |
| Job objects | memory only | Gone when the helper exits; everything in them is killed |
| Logs | VCC\logs | Bounded: job logs ≤ 300 files / 1 GB; daily logs 50 MB each, 30 days |

## Crash and failure behaviour (tested on Windows)

- Helper killed outright: every job and every child, including detached ones, ends (KILL_ON_JOB_CLOSE).
- Sandbox can't be built (any grant, limit, token or desktop step fails): nothing starts; no weaker fallback.
- Helper can't load the sandbox (wrong Java, not Windows): every job is refused, and workbench_status says why.
