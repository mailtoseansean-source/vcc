# Stage 1 decisions and deferred items

Calls made while building stage 1 without asking Sean, each with what it costs if wrong, then the review items left for later.

## Rulings
- Setup: Ruling: initial docs commit pushed to main — the repo was empty and needs a default branch for Actions and Releases — cost if wrong: one docs commit on main.
- Setup: Ruling: execution method Native (inline) — Sean gave the repo in reply to the plan without choosing; I recommended Native — cost if wrong: no per-task reviewer.
- - T6 SafetyState interface omits resetSession() but T8 calls it. Ruling: add `void resetSession()` (clears trust) to SafetyState — cost if wrong: none.
- - T4 McpHttpServer vs T5 bridge: bridge POSTs to http://127.0.0.1:<port>/mcp with Authorization: Bearer <token>; consistent once T4 fixes the auth header. Ruling: auth header is `Authorization: Bearer <token>` — the spec says token auth without naming a header — cost if wrong: none, both sides are ours.
- Task 1: Ruling: CI uses JDK 25 to run Gradle with release 21, as the 1.21.11 example mod does; the workflow also publishes the jar to a 'dev' pre-release and has an [probe] step that prints 1.21.11 signatures — cost if wrong: none
- Task 2: Ruling: added ToolResult.firstText() and ToolRegistry.definition(name) for the operation log and the confirmation check — cost if wrong: none
- Task 3: Ruling: unsupported-version code is -32022 with data {supported, requested} (2026-07-28 schema via Context7); modern tools/list also carries ttlMs 0 and cacheScope private; supportedVersions lists 2026-07-28 first — cost if wrong: a strict modern client could reject a field
- Task 4: Ruling: also reject a non-local Host header (DNS rebinding) and JSON arrays (batching is gone since 2025-06-18); port 0 allowed for tests; auth is 'Authorization: Bearer' — cost if wrong: a client sending Host as a LAN name gets 403
- Task 5: Ruling: the top-level id comes from a depth-aware scanner instead of the plan's regex — the regex would pick an "id" nested in tool arguments — cost if wrong: none
- Task 5: Ruling: the bridge forwards requests concurrently (thread per request) so a 60 s Allow/Deny wait doesn't block pings; HTTP client uses NO_PROXY so a system proxy on Sean's PC can't capture loopback traffic — cost if wrong: none
- Security: Ruling: Fabric's mixin runs client commands from ClientPacketListener.sendCommand, so run_command must refuse any command whose root is a client-side command (else Claude could run /vcc resume or /vcc trust on) — will add CommandPolicy.isClientSide + dispatcher check in Task 10 — cost if wrong: safety bypass
- Task 11: Ruling: pose screenshots verify the move by reading the player position after the tp instead of checking op level 2 (the 1.21.11 permission API changed to PermissionSet) — cost if wrong: none, the result reports the real position
- Task 6: Ruling: added Confirmations.denyAll() (emergency stop denies open prompts), CommandPolicy.root()/isClientSide(), and a namespace-stripped root so minecraft:tp @s counts as self-teleport — cost if wrong: none
- Task 8: Ruling: Claude connects through the stdio bridge for both the desktop app and Claude Code (no token pasted anywhere); the mod copies itself to ~/.vcc/vcc-bridge.jar so the config survives mod updates and writes ~/.vcc/claude_desktop_config_snippet.json using the Java that runs Minecraft — cost if wrong: Sean edits one path by hand
- Task 9: Ruling: get_heightmap walks down from WORLD_SURFACE skipping air, plants, leaves and logs (client heightmaps may not include MOTION_BLOCKING_NO_LEAVES) and takes an optional step (1-16) chosen so at most 4096 columns come back — 256x256 at step 1 would be ~800 KB of JSON — cost if wrong: coarser data unless Claude passes step 1
- Task 10: Ruling: feedback lines matching vanilla failure text (Unknown or incomplete command, <--[HERE], Incorrect argument, ...) make the result isError; one command at a time — cost if wrong: an unusual error string reads as success text (still shown verbatim)
- Task 11: Ruling: added returnAfter (default true) to tp the player back after a pose shot — cost if wrong: none
- Final: Ruling: keep this workspace until the in-game checklist runs (stage 1 not finished) — cost if wrong: none

## Fixed after the code review
- C1 emergency stop re-checked on the game thread right before sendCommand — checkNotStoppedThrowsWhileStopped RED→GREEN, suite 105/105
- I1 tp @s asks outside creative/spectator; pose shots refuse in survival; position check inside try so the return tp runs; take_screenshot readOnlyHint false — selfTeleportAsksOutsideCreative RED→GREEN, suite 105/105 (client part compile-verified only)
- I2 kick characters rejected before sending — disallowedCharactersAreFound RED→GREEN, suite 105/105
- I3 End key polled while the pause menu or an inventory is open (not in chat/text screens) — client only, compile-verified; checklist 11 covers it
- I4 screenshot refuses while a menu is open, names it and F3+P; vcc_status reports the open screen — client only, compile-verified; checklist 12
- I5 one screenshot at a time; HUD restore through Minecraft.execute (also covers M4) — client only, compile-verified
- I6 bridge re-reads the port from bridge.json per request unless --port — portIsReReadFromBridgeJsonEachRequest RED→GREEN, suite 105/105
- I7 only commands.*/command.*/argument(s).*/parsing.*/permissions.* translations count as feedback; other system lines listed apart and never flip isError — separatesCommandFeedbackFromOtherSystemLines RED→GREEN, suite 105/105
- M1 (promoted) only minecraft: counts as vanilla; namespaced client commands caught — otherNamespacesNeedConfirmation, namespacedClientCommandsAreDetected RED→GREEN
- M2 (promoted) trust needs a typed 4-letter code within 30 s — trustNeedsTheTypedCodeInTime RED→GREEN
- M3 (promoted) late-start race: compare-and-set; a started task is waited for (up to 2x timeout) — startedTaskIsWaitedFor RED→GREEN

## Deferred minor items
- M4 screenshot cleanup goes through the abandonable caller (HUD can stay hidden after a >10 s freeze)
- M5 blocked calls during the stop are not in the operation log
- M6 HTTP pool of 4 threads; 4 pending prompts block ping for up to 60 s
- M7 get_player lacks hunger; vcc_status lacks position, op status, time, weather
- M8 port picked then bound later; tiny race
- M9 trust mode runs commands without a chat echo
