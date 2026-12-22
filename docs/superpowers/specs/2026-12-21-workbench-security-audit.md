# VCC workbench: security audit (stage 3; 0.3.0 was held back by the fourth review, 0.3.3 is the candidate)

Scope: the unsandboxed helper (`vcc-workbench.jar`, Java 25, Sean's account) as the boundary between Claude, the sandboxed jobs and Sean's PC. Passing tests mean the tested protections were enforced in those tests, on that machine. They don't prove complete security. Nothing here counts as verified on Sean's PC until `sandbox_selftest` passes there.

Revised after the second (H1, H2, M1-M9, L1-L10) third and fourth independent reviews. The same reviewer re-checked the fixes made after the fourth review; its last five small findings were fixed after that and are tested, not re-reviewed. Where this document earlier claimed more than the code did, the claim is corrected below and the change is noted.

## Enforcement vs permission checks

| Protection | Kind |
|---|---|
| Files only in granted folders (plus listing names in their parent folders); Sean's registry (one test key under HKCU\Software checked; keys Windows opens to every app were not surveyed); network off unless allowed | Enforced by Windows (AppContainer). Tested by probes on the CI runner; Sean's PC still to test |
| Clipboard, screen capture, other windows | Enforced by Windows: the private desktop (only VCC sandboxes may use it) plus job UI limits. Screen capture is blocked only because of the private desktop; on the normal desktop it was not |
| Memory, CPU, process count, no breakaway, kill on stop/close/helper death | Enforced by Windows (Job Object), limits read back after setting |
| Clean environment block | Enforced by construction (the child only ever gets the block the helper builds) |
| Process starts only after limits, job assignment and token checks pass | Enforced by the launch order (suspended until verified) |
| Disk limit per job, 10 GB free-space floor (`disk.floor.gb`), log size caps | Helper check every 20 s, not Windows (no per-folder quota without admin). A job can overshoot between checks. NTFS alternate data streams are not counted; the free-space floor still stops every job |
| Allow windows | Helper permission check. Allow needs a mouse press and release that a low-level hook saw, that Windows does not flag as injected, both on the Allow button itself with no other window over it, each click used once. Keyboard, SendInput and posted window messages don't count (tested). Covered, moved or look-alike windows are checked too, but that part and a real click at other display scalings are untested. **It is not protection against a program already running as Sean:** such a program can edit `~/.vcc/workbench/approvals.json` or replace the helper. Sandboxed jobs can't reach either |
| Approval binding (scripts, tasks, flags, internet, sandbox, writes, helper jar SHA-256), task/flag allowlists, server.properties checks, plugins only from builds/ | Helper permission checks |

## Inputs the helper treats as untrusted

| Input | Where | Handling |
|---|---|---|
| Job output (build logs, server console, plugin text) | JobRunner pump, tool results | Lines capped, 50 MB per job; controls, escape codes, format/bidi/zero-width/tag characters, private-use and line/paragraph separators removed; fenced with a random per-response tag that the output can't predict, and fence-like lines in the output are altered. Not redacted (earlier versions claimed redaction) |
| Allow-window previews of build scripts | WorkbenchTools.preview | Not redacted (they are Sean's own files), cleaned of hidden characters, up to 400 lines of up to 8 files; anything left out is named in the window |
| Files in project and server folders (sandbox-writable) | fingerprint, preview, server.properties, eula.txt, configs, plugin copy | No link or junction on the path; opened NOFOLLOW_LINKS; reads capped at 4 MB; hashes streamed and capped at 1 GB |
| Jars and test reports in build/ | OutputOrganizer | Only jars written after the job started; links and junctions skipped; opened NOFOLLOW_LINKS; caps: 256 MB per jar, 16 MB per report file, 5000 files and 1 GB per build; never overwrites; never run by the helper. (Earlier versions followed links here.) |
| MCP arguments from Claude | WorkbenchTools | Names, tasks and flags validated by pattern or allowlist; paths resolved inside the workspace only |
| PaperMC answers | PaperDownloads | Hosts fixed (fill/fill-data.papermc.io), no redirects, size and SHA-256 checked, Sean allows the exact file |
| Relay traffic | Relay | Bytes copied only, never parsed or logged; 127.0.0.1 only; 8 connections. The helper's listener closes when its server job ends for any reason and on emergency stop |

## What the helper itself can do (it is not sandboxed)

It runs as Sean, never elevated (refuses to start elevated). It can read and write anything Sean can. So the helper must never:
- run a command or program named by a job or by job output
- follow a link inside a sandbox-writable folder (checked; NOFOLLOW, including when copying build outputs)
- load classes or plugins from the workspace (the relay inside the sandbox runs from a copy of the helper jar under VCC\sandboxes\shared\bin; the helper never loads that copy)
- pass its own environment to a job

Supply chain of the helper's own build: the Gradle distribution is pinned by SHA-256 in `gradle-wrapper.properties`, and every downloaded dependency by SHA-256 in `gradle/verification-metadata.xml` (generated on Linux and Windows, which agreed). Jars that Fabric Loom generates locally (remapped and merged Minecraft and Fabric API jars) differ by OS, so they are trusted by rule; their inputs are verified.

Builds run with `--offline` unless Sean allows internet for that run. The helper keeps its own copy of the Gradle zip in VCC\downloads\gradle (no sandbox can write there), checks it against the pinned SHA-256, and gives it to each build to unpack fresh, so an earlier build can't leave a modified Gradle behind. The sandbox is reserved before the build scripts are hashed and stays reserved until the build has started, so no other job there can change files between the check, the Allow window and the launch.

Residual risks:
- A bug in the helper's handling of untrusted files or output would run with Sean's rights. Mitigation: small surface, size caps, no parsing beyond line splitting, properties and two YAML flags.
- Claude (the MCP client) is trusted to call tools. The Allow windows are the human check for anything that runs code or touches the network. Claude never clicks them, and the window refuses clicks Windows marks as injected.
- An approved build can leave things for the next build of the same project: its Gradle home caches (including compiled build scripts) and its build folder aren't re-checked, only the scripts, the pinned Gradle zip and downloaded dependencies are. It stays inside that project's sandbox.
- `gradle_run` with `clean: true` deletes that state (build outputs, Gradle home, sandbox home and temp) and fetches everything again. Files a build wrote among the sources are not state it can tell apart; restore a backup for those.
- Build scripts, source code and tests all run as code Sean is allowing; the Allow window says so.

## Filesystem races (links, junctions, hard links)

- From inside the sandbox (probes on the CI runner): making a junction to the home folder is refused, or if made, reading through it is denied; hard links to Sean's files are refused; symlinks need a privilege the sandbox lacks.
- From the helper: reads and writes of single files in sandbox-writable folders check each folder on the path and open the file NOFOLLOW_LINKS. Folder walks (disk count, Gradle cleanup) never enter a link or junction; cleanup deletes the link itself. The build fingerprint refuses the build if a link or junction could hide build code.
- The administrator command (0.3.3) finds out whether it is elevated from its own token instead of starting whoami, checks owner and permissions of its jar and folder, changes all three folders or none, and compares the undo with the saved originals. CI runs the exact commands in Windows PowerShell (`scripts/admin-step-test.ps1`).
- Folder grants check that the folder, and every folder above it inside VCC, is real, then run icacls, which would follow a junction swapped in after that check.
- Parent-folder entries (ParentAcl) use one handle for read, change, check and undo, refuse junctions, and ask Windows for the handle's real path, so a swapped folder higher up is caught.
- The path checks above are check-then-use, so on their own they could be raced by code that can write in that folder. The defence is that no such code runs: the helper reads, writes, grants or cleans a project's or server's folders only while that sandbox is reserved and has no process. Builds hold it from before the first check until the launch, and outputs are copied before it is released. `server_install`, the EULA step and `server_start` need a stopped server. The join relay, which does start beside a running server, creates and grants nothing in the server's folders.
- What still touches a folder while sandboxed code runs: the disk counter (reads names and sizes only; the worst case is a wrong count that stops the job) and the relay's socket file (the helper connects to it and copies bytes), and `workbench_status` and project lookup check whether files exist.
- Not covered: a program running as Sean outside the sandbox can swap folders at any time. Opening every path part by handle would add a second layer; it isn't built.
- Windows itself also checks junctions made by sandboxed processes (the target must be writable for the sandbox). That was found by reverse engineering, has been bypassed in the past, and Microsoft doesn't document it as a guarantee, so nothing here relies on it.
- Not covered: Windows redirection guard (L5) isn't turned on; the checks above don't depend on it.

## What persists on the PC, and how to remove it

| Item | Where | Remove |
|---|---|---|
| AppContainer profiles (vcc.build.*, vcc.server.*, vcc.selftest, vcc.probe.*) | HKCU\Software\Classes\Local Settings\...\AppContainer\Mappings, %LOCALAPPDATA%\Packages\<name> | Deleted by the helper when a sandbox's last job ends and at every helper start (for leftovers after a crash). The storage folder counts toward the job's disk limit while it runs |
| Folder grants (a sandbox's SID on its own folders) | ACLs inside VCC, plus read-only grants on the JDK folder | Every entry the helper adds is recorded first in `~/.vcc/workbench/granted.tsv`; `--revoke-sandbox-grants` removes them all. icacls may leave explicit copies of the SYSTEM/Administrators/owner entries on granted folders; no sandbox entry remains (tested) |
| Parent-list entries | Inside VCC: one entry per sandbox SID (a sandbox can list names in the folders above its own, such as VCC\plugins, so it can see which projects exist; it can't list or read inside another project). Outside VCC: the shared capability "vccworkbenchparentlist" on C:\Users\mailt, C:\Users, C:\ | Inside: `--revoke-sandbox-grants`. Outside: `--parent-list revoke` (C:\ and C:\Users need an admin terminal). A backup of the previous permissions is written as a new file for every change |
| One-time admin step | C:\, C:\Users and the home folder (the helper never changes these by itself) | Runs only from a copy of the helper under Program Files whose SHA-256 matches `--expect-sha256`; prints the jar SHA-256; the Java running it must also be under Program Files, and it refuses if Java option variables or agents are set (an agent loaded before the check could still defeat it, so use a fresh admin terminal). `--revoke-sandbox-grants` refuses to run as administrator. The jar's check of itself can't prove a swapped jar wrong, so Sean checks the copy with certutil first; backups kept next to that admin-only copy. `plan` changes nothing and shows before/after |
| Private desktop "vcc-sandbox-<random>" | memory only | Gone when the helper exits |
| Job objects | memory only | Gone when the helper exits; everything in them is killed |
| Backups | VCC\backups (no sandbox can write or read it) | 5 per project, 3 per server, 20 GB in all by default, plus pinned ones (`VCC\workbench.properties`). Plain zips; not a copy on another drive |
| Logs | VCC\logs | Bounded: job logs ≤ 300 files / 1 GB; daily logs 50 MB each, 30 days |

`workbench_status` only reads permissions; it never changes them (an earlier version granted folders while reporting).

## Fail-closed behaviour

- Sandbox can't be built (any grant, limit, token, desktop or storage-folder step fails): nothing starts; no weaker fallback.
- Helper can't load the sandbox (wrong Java, not Windows): every job is refused, and workbench_status says why.
- Helper can't check for the STOP file, or can't read free disk space: acts as stopped / full.
- Disk count meets a folder or file it can't read: the job counts as over its limit and is stopped.
- Self-test probes report DENIED only when Windows actually refused (access denied, missing privilege, blocked name lookup or socket); any other failure is an ERROR and fails the check, except the localhost check, which passes when the test listener saw no connection. The memory check passes only with proof the probe ran and stopped at the cap.

## Crash behaviour (tested on the CI runner)

- Helper killed outright: every job and every child, including detached ones, ends (KILL_ON_JOB_CLOSE).
- AppContainer profiles left by a crash are removed at the next helper start.
