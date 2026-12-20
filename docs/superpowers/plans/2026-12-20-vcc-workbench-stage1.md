# VCC workbench stage 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A local stdio MCP helper that builds and tests Gradle projects in `C:\Users\mailt\VCC` with Java 21, under
the stage 1 rules of the design.

**Architecture:** New module `vcc-workbench` (plain Java 21) on top of `vcc-core`'s `McpProtocol`, `ToolRegistry` and
`ToolResult`. Small single-purpose classes: workspace paths, stop switch, redactor, log, startup checks, Java locator,
approvals, build-script fingerprints, job runner, output organizer, tools, main loop. Runnable fat jar with Gson.

**Tech Stack:** Java 21, Gson 2.11 (bundled), JUnit 4.13.2, Swing (approval window), Gradle wrapper of the repo.

**Spec:** `docs/superpowers/specs/2026-12-20-vcc-workbench-design.md`

## Global Constraints

- Package `dev.valeria.vcc.workbench`; `--release 21`; no new dependencies besides Gson (already used).
- Everything the helper touches resolves inside `--root`; anything else is refused with a plain message.
- Jobs run as argument lists through `ProcessBuilder`, never a shell. Wrapper: `gradlew.bat` on Windows, `gradlew` elsewhere.
- Gradle tasks match `[A-Za-z0-9:_-]+`; flags only `--stacktrace`, `--info`, `--offline`, `--console=plain`,
  `--no-daemon`, `--refresh-dependencies` (no `--scan`: it uploads build data).
- Project folders: direct children of `plugins/`, `mods/` or `source/` that contain the wrapper script.
- Build time limit 20 min; a call returns within 50 s with a job id if still running; `job_status` waits up to 45 s.
- Gradle runs with `JAVA_HOME` = the located Java 21 and `-Dorg.gradle.jvmargs=-Xmx3g`.
- Log lines: `logs/workbench-YYYY-MM-DD.jsonl`; job output: `logs/jobs/<id>.log`; redaction before every write.
- Approval window: always on top, Deny default, closes as Deny after 120 s.
- The helper exits at startup when elevated (Windows) or when no ancestor process name contains `claude`,
  unless `--allow-any-parent`.
- Emergency stop: `<root>/STOP` exists → every job tree killed within 2 s, new jobs refused with
  "Emergency stop is on. Delete VCC\STOP to resume."

## Review Focus

1. A project path with `..`, an absolute path, or a link pointing outside the root → refused (test in Task 2).
2. Build files changed after approval (one byte in `build.gradle`) → approval asked again (Task 6).
3. A build that hangs or spawns child processes → killed with its children at the limit or on stop (Task 7).
4. Secrets in Gradle output or arguments (`ghp_…`, `password=…`, `Authorization: Bearer …`) → never reach a log (Task 3).
5. No Java 21 installed or only 25 → `gradle_run` refuses with a message naming what it looked for (Task 5).

---

### Task 1: Module, fat jar, CI release protection

**Files:** Modify `settings.gradle`, `.github/workflows/build.yml`; create `vcc-workbench/build.gradle`,
`scripts/workbench-test-local.sh`.

- [ ] `settings.gradle` includes `vcc-workbench`. `vcc-workbench/build.gradle`: `java` plugin, `implementation project(':vcc-core')`,
  `implementation 'com.google.code.gson:gson:2.11.0'`, JUnit 4.13.2 tests, jar with `Main-Class: dev.valeria.vcc.workbench.Main`
  and every runtime jar unpacked into it (`duplicatesStrategy = EXCLUDE`), archive name `vcc-workbench-<version>.jar`.
- [ ] Workflow: `Publish dev release` only when `github.ref == 'refs/heads/vcc-stage1'`. New step for other branches on push:
  delete and recreate pre-release `build-<branch with / replaced by ->` holding the client jar and the workbench jar.
  Upload artifact also includes `vcc-workbench/build/libs/*.jar` and its test reports. The `dev` release also gets the workbench jar.
- [ ] `scripts/workbench-test-local.sh`: like `core-test-local.sh`, compiles core main + workbench main + workbench tests, runs JUnit.
- [ ] Commit.

### Task 2: Workspace paths and stop switch

**Files:** `Workspace.java`, `StopSwitch.java`, tests `WorkspaceTest`, `StopSwitchTest`.
**Produces:** `Workspace(Path root)`; `Path resolve(String relative)` throws `WorkbenchException`;
`List<Path> projects()`; `Path projectDir(String name)`; `static List<String> LAYOUT`; `List<String> init()` (created names).
`StopSwitch(Path root)`; `boolean isOn()`; `void turnOn(String reason)`; `Optional<String> blockReason()`.

- [ ] Tests: `resolve("../x")`, `resolve("C:\\x")`/`resolve("/etc")`, symlink out of root → exception; `resolve("mods/a")` ok;
  `projectDir("a")` finds `mods/a` with wrapper, refuses without wrapper; `init()` creates missing layout folders and never
  touches existing files; `StopSwitch` on when `STOP` exists, message as in constraints.
- [ ] Implement (real-path check on the nearest existing ancestor), run tests, commit.

### Task 3: Redactor and log

**Files:** `Redactor.java`, `WorkbenchLog.java`, tests.
**Produces:** `static String Redactor.redact(String)`, `static JsonElement Redactor.redact(JsonElement)`;
`WorkbenchLog(Path logsDir, Clock)`, `void event(String kind, JsonObject details)`.

- [ ] Tests: `ghp_` + 36 chars, `github_pat_…`, `password=hunter2`, `"token":"abc"`, `Authorization: Bearer x.y.z`,
  `-Dkey=…` with key/secret/token/password in the name, base64 runs ≥ 40 chars → `***`; ordinary build output unchanged;
  log line written to `workbench-<date>.jsonl` with redacted details.
- [ ] Implement, run, commit.

### Task 4: Startup checks

**Files:** `StartupChecks.java`, test.
**Produces:** `static boolean isElevated(String whoamiGroupsOutput)` (contains `S-1-16-12288` or `S-1-16-16384`);
`static boolean hasClaudeAncestor(ProcessHandle self, int depth)`; `static Optional<String> refuseReason(boolean elevated, boolean claudeParent, boolean allowAnyParent)`.

- [ ] Tests on sample `whoami /groups` outputs (medium → false, high → true) and the refusal matrix.
- [ ] Implement (`whoami /groups` run only on Windows), run, commit.

### Task 5: Java 21 locator

**Files:** `JavaLocator.java`, test.
**Produces:** `static Optional<Path> find21(Optional<Path> override, List<Path> searchDirs)`; `static List<Path> DEFAULT_SEARCH`
(`C:\Program Files\Eclipse Adoptium`, `C:\Program Files\Java`, `C:\Program Files\Microsoft`).

- [ ] Tests with temp dirs: picks highest `jdk-21*` that has `bin/java(.exe)`; ignores `jdk-25*`; override must look like a 21
  (`release` file `JAVA_VERSION="21`); empty when none.
- [ ] Implement, run, commit.

### Task 6: Approvals and build-script fingerprints

**Files:** `Approvals.java` (interface), `SwingApprovals.java`, `ApprovalStore.java`, `BuildFingerprint.java`, tests (fake approvals).
**Produces:** `interface Approvals { boolean ask(String title, String body); }`; `ApprovalStore(Path file)`,
`boolean isApproved(String key, String hash)`, `void approve(String key, String hash)`;
`static Map<String,String> BuildFingerprint.files(Path project)`; `static String BuildFingerprint.hash(Map)`.

- [ ] Tests: fingerprint covers `*.gradle`, `*.gradle.kts`, `gradle.properties`, `settings.*`, `gradlew*`,
  `gradle/wrapper/*`, `gradle/*.toml`, `buildSrc/**`; changes when one byte changes; ignores `src/`; store persists approvals.
- [ ] Swing window: title, body (project, changed files), Allow / Deny, Deny focused, auto-Deny after 120 s, always on top.
- [ ] Implement, run, commit.

### Task 7: Job runner

**Files:** `JobRunner.java`, `Job.java`, test.
**Produces:** `JobRunner(Path logsDir, StopSwitch, WorkbenchLog)`; `Job start(String kind, List<String> command, Path dir, Map<String,String> env, Duration limit)`;
`Job.waitFor(Duration)` returns state; `Job.state()` (`running|done|failed|timed_out|cancelled|stopped`), `exitCode()`,
`tail(int lines)` (redacted), `id()`; `void cancel(String id)`; `void killAll(String why)`.

- [ ] Tests (Linux, `sh -c`): output captured to `logs/jobs/<id>.log`; a `sleep 30` job with 1 s limit ends `timed_out`
  and its child `sleep` is gone; `killAll` ends running jobs as `stopped`; start refused while stop is on.
- [ ] Implement (`ProcessHandle.descendants()` then the process, `destroyForcibly`), stop watcher polls every 1 s, run, commit.

### Task 8: Output organizer

**Files:** `OutputOrganizer.java`, test.
**Produces:** `static Path collect(Path root, Path project, String projectName, Instant when)` → `builds/<name>/<version>-<yyyyMMdd-HHmmss>/`
with `build/libs/*.jar` (sub-modules too) and `test-results/<name>/<stamp>/` with `build/reports/tests` and `build/test-results`.

- [ ] Tests: jars copied, existing folders never overwritten (second call same second gets `-2`), version read from `gradle.properties`
  `version=` or `unversioned`.
- [ ] Implement, run, commit.

### Task 9: Tools and main loop

**Files:** `WorkbenchTools.java`, `Main.java`, `StdioServer.java`, tests `WorkbenchToolsTest`, `StdioServerTest`.
**Produces:** tools `workbench_status`, `workspace_init`, `java_info`, `gradle_run {project, tasks[], flags[]}`,
`job_status {id}`, `job_cancel {id}`, `emergency_stop {reason}`.

- [ ] `gradle_run`: stop check → project lookup → Java 21 → fingerprint approval → job with constraints → wait 50 s →
  on finish collect outputs → result text: state, exit code, duration, last 60 lines, output folders.
- [ ] Tests: `tools/list` has the seven tools; `gradle_run` with a fake wrapper script runs and reports; unapproved fingerprint
  with fake Deny → refused and logged; invalid task `build;del` refused; stdio loop answers `initialize` and `tools/call`.
- [ ] `Main`: parse `--root`, `--java21`, `--allow-any-parent`; startup checks; logs to stderr; run loop.
- [ ] Run all tests, CI build on the branch, commit, push.
