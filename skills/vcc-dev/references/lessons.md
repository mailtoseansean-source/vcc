# Lessons

One entry per lesson: date, what happened, the rule. Newest last. When this file passes about 150 lines, merge
entries that say the same thing into one rule and drop ones a later fix made obsolete.

- 2026-12-20. After the mod went from 0.1.0 to 0.2.0, `vcc_status` reported 0.2.0 but the old 7-tool list stayed.
  Rule: the Claude app reads the tool list at startup. Minecraft first, then quit Claude from the tray, then reopen.
- 2026-12-20. `trustMode` became `autoMode` in 0.2.0, and auto mode is on by default. Rule: with auto mode on,
  confirm destructive edits with Sean in chat before running them.
- 2026-12-20. Sean asked to place `vcc_test_castle`, but the file was only in the repo (`examples/castle/`).
  Rule: if `inspect_schematic` can't find a file, look in the repo, then copy it to `<profile>\schematics` through
  the folder bridge.
- 2026-12-20. `inspect_build` failed twice with "camera didn't reach the pose": Sean was flying around between its
  teleports. Rule: before `inspect_build` or pose screenshots, ask Sean to keep his hands off the controls.
- 2026-12-20. Minecraft paused when Sean switched to the Claude app, which blocked screenshots. Rule: ask for F3+P
  once per game session; check `paused` in `vcc_status` before visual work.
- 2026-12-20. A 64x64 heightmap at step 1 was about 4,000 columns of JSON in context. Rule: use one-row or
  one-column profiles and thin `read_blocks` slices, drawn with `scripts/view_blocks.py`.
- 2026-12-20. `run_command setblock ~ ~2 ~` landed 12 blocks from the position read seconds earlier: Sean moved in
  between. Rule: `~` is relative to the player when the command runs. Use absolute coordinates for edits.
- 2026-12-20. Computer use can't type into terminals, VS Code or File Explorer (click only), and the Minecraft
  window can't be granted at all. Rule: shell work needs a shell route or Sean; game work goes through the VCC tools.
- 2026-12-20. A pushed development branch would have replaced the `dev` release Sean runs. Rule: only `vcc-stage1`
  publishes `dev`; branches publish `build-<branch>`. Check `gh api repos/<o>/<r>/releases` after every push.
- 2026-12-20. Gradle left a daemon running after a build, outside the job's time limit and emergency stop. Rule: the
  workbench always passes `--no-daemon`; after an end-to-end test, check `pgrep -fc GradleDaemon` is 0.
- 2026-12-20. Java reads `user.home` from the system, not the `HOME` variable. Rule: in tests, put files the helper
  reads from the home folder under the real `user.home`.
- 2026-12-20. The "started by the Claude app" check passed in the cloud because Claude Code's own binary is named
  `claude`. Rule: it checks names only, so call it a guard, not authentication. The real boundary is stdio: no port.
- 2026-12-20. With no screen, the Allow window can't open and every approval is a Deny. Rule: that is the intended
  fail-closed behaviour; approve test projects with `ApprovalStore` from the jar's classes instead.
- 2026-12-20. An outside security review of workbench stage 1 found 12 problems that 53 passing tests missed: task
  names that were really Gradle options (`-p src` skipped approval), build logic the fingerprint didn't hash (case
  variants, included builds, Gradle home init scripts, parent settings files), a redactor that froze on long lines,
  caches written outside the workspace, unbounded logs. Rule: for any code that guards Sean's PC, run a separate
  reviewer told to find flaws, then rerun its probes after fixing.
- 2026-12-20. The helper's in-process Allow window never showed on Sean's PC: the Claude app starts local connectors
  with hidden windows, and Windows applied that to the helper's first window. Rule: any window the helper shows runs
  as its own `javaw` process with a taskbar button.
- 2026-12-20. With no screen, the separate window program crashed and exited 0, which was read as Allow. Rule: only
  exit code 73 means Allow; every crash is Deny. Test fail-closed paths on the real CI jar, not only in unit tests.
- 2026-12-20. A CI build failed with HTTP 429 from Maven Central. Rule: that's a temporary limit; rerun the run once
  with `gh api -X POST repos/<o>/<r>/actions/runs/<id>/rerun`.
- 2026-12-21. The Claude app locks the running helper jar, so an update can't overwrite it. Rule: every update gets a
  new version number and file name; then the config line changes and Claude restarts.
- 2026-12-21. Sean prefers replacing the whole Claude config over editing one line. Rule: keep the last validated full
  config in the workspace outputs, change it, validate it with a JSON parser, send it as a file (long lines break in chat).

## 2026-12-21: stage 3 sandbox

- AppContainers block localhost INTO the sandbox, even with CheckNetIsolation LoopbackExempt. Localhost inside one
  sandbox works, and an AF_UNIX socket file in the sandbox's folder works from outside: that is the relay.
- Java's toRealPath lists every parent folder, so AppContainer Java needs list access on each parent. Drive letters
  (subst/DefineDosDevice) avoid that but break java.io.File.createTempFile inside the sandbox (error 144), which
  Gradle and JNA need. Use real paths plus one list-only entry per parent.
- icacls and SetNamedSecurityInfo re-walk every file under the folder: on C:\ that never finishes. Change one folder
  with SetKernelObjectSecurity on a handle, keep the DACL's P/AI flags (SetSecurityDescriptorControl), read back.
- Screen capture still worked from an AppContainer on Sean's desktop; a private desktop blocks it.
- The GitHub windows runner is admin: it hides admin-only steps. Test the non-admin path separately.
- 2026-12-21, second review. A self-test that maps every exception to "DENIED" passes for the wrong reason; count only
  access-denied style refusals. A test must prove the protected thing ran (e.g. memory probe allocated before it stopped).
- Same-user automation (including Claude's computer use) can click an approval window. Only a low-level mouse hook
  that rejects LLMHF_INJECTED clicks tells Sean's hand from software.
- An AppContainer also gets its own storage folder outside the workspace (%LOCALAPPDATA%\Packages\<name>): count it
  toward disk limits and delete the profile when the sandbox is done.
- One shared parent-list capability inside the workspace let every sandbox list other projects' folder names. Use the
  sandbox's own SID inside the workspace; the shared capability only above it.
- icacls /grant then /remove doesn't round-trip a DACL exactly (explicit admin copies, AI flag). Entries written with
  SetKernelObjectSecurity do. Check "no sandbox entry left", not byte equality, for icacls-granted folders.
- Pushing again cancels the running CI workflow (concurrency). Batch commits, then push once.
- 2026-12-21, third review. On Windows Java reports a junction as isDirectory AND isOther, not isSymbolicLink:
  Files.walk, Files.list recursion and deleteTree walk straight through it. Use Links.isPlainDir/plainFiles/deleteTree.
- A global "last click was real" check is beaten by PostMessage after any real click. Tie the hook's point to the button.
- Reserve a sandbox before hashing what will run in it, and hold it until the launch.
- For permission changes keep one handle for read, change, check and undo, and compare GetFinalPathNameByHandleW.
- 2026-12-21, fourth review. Don't tell Sean findings are "dealt with" on green tests alone: ask of each test whether it
  would fail on the old code, and get the fixes reviewed.
- Name sandboxes and reservations from the real folder (toRealPath), never the typed name: Windows ignores case.
- Skipping a link while hashing build files hides code. Refuse the build instead.
- Close check-then-use races by making sure no sandboxed code runs, not by trusting Windows' junction rule.
- 2026-12-22. Files moved into a folder by rename keep the permissions of where they were created (Windows). Extract a
  restore inside the target folder, or the sandbox can't open the restored files.
- Excluding every folder called "build" loses Java packages named build. Only exclude it directly inside a Gradle module.
- 2026-12-21. Java reserves 1/64 of the PC's RAM at start (512 MB on Sean's 32 GB). Give every probe or small-limit JVM an -Xms.
- 2026-12-21. Gradle 9's wrapper deletes its zip after unpacking. The helper keeps a checked copy in VCC\downloads\gradle and supplies it before each build. Test sequences (pin, offline, offline again), not only the first run.
- 2026-12-21. Gradle doesn't track values given to `expand`: changing only the version left the old plugin.yml in the jar. Declare `inputs.property 'version', ...` in processResources.
