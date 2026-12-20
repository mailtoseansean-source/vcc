# VCC Stage 1: Connection Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Fabric 1.21.11 client mod that lets Claude connect to Sean's running game over a local, authenticated MCP connection and read the world, run confirmed commands and take screenshots.

**Architecture:** `vcc-core` is plain Java 21 (protocol, registry, HTTP transport, stdio bridge, safety, logs) and is fully unit-tested without Minecraft. `vcc-fabric-client` wires it into the game: tools run on the client main thread, the HTTP server listens on 127.0.0.1, and the same jar runs as a stdio bridge for the Claude desktop app.

**Tech Stack:** Java 21, Gradle 9.9.4, Fabric Loom 1.20-SNAPSHOT (`net.fabricmc.fabric-loom-remap`), Mojang mappings, Fabric Loader 0.20.1, Fabric API 0.141.7+1.21.11, Gson (provided by Minecraft), JUnit 4.13.2, JDK `com.sun.net.httpserver`.

**Spec:** `docs/superpowers/specs/2026-12-20-vcc-toolkit-design.md`

## Global Constraints

- Minecraft 1.21.11, Fabric Loader 0.20.1, Fabric API 0.141.7+1.21.11, Java 21 (`options.release = 21`).
- Loom plugin id `net.fabricmc.fabric-loom-remap`, version `1.20-SNAPSHOT`; mappings `loom.officialMojangMappings()`.
- Gradle wrapper 9.9.4, copied from FabricMC/fabric-example-mod branch `1.21.11`.
- Java package root `dev.valeria.vcc`; mod id `vcc`; core classes under `dev.valeria.vcc.core`.
- `vcc-core` imports nothing from `net.minecraft`, Fabric or Bukkit. Its only library is Gson (`compileOnly`), and the stdio bridge uses no library at all.
- HTTP binds `InetAddress.getLoopbackAddress()` only. Default port 25710; if taken, try 25711 to 25719.
- Token: 32 random bytes, base64url without padding (43 chars), file `config/vcc/token`, compared with `MessageDigest.isEqual`.
- MCP versions: legacy `2025-11-25`, `2025-06-18`, `2025-03-26` via `initialize`; modern `2026-07-28` via per-request `_meta`.
- Server info: name `vcc-fabric-client`, version from `gradle.properties` `version` (start `0.1.0`).
- No tool may claim success for an action that did not happen; failures return `isError: true` with a plain message.

## Review Focus

1. A tool called while Sean is on the title screen or a loading screen should return `isError` "Not in a world", never hang or throw. Test in Task 8 (`MainThreadCaller`) and Task 9 (`requireWorld`).
2. Port 25710 already used (a second game instance, another MCP mod) should move to the next free port and record it in `~/.vcc/bridge.json`. Test in Task 4 (`PortPicker`).
3. A `read_blocks` or `get_heightmap` box that touches unloaded chunks should name the missing chunks, never report them as air. Test in Task 9 (`ChunkCoverage`).
4. The game thread busy or frozen should make the tool fail after 10 s while the HTTP thread stays usable. Test in Task 8 (`MainThreadCaller` timeout).
5. Other players' chat on a server must not end up in `run_command` results. Only system/game messages that arrive in the capture window count. Test in Task 10 (`FeedbackCollector`).

---

### Task 1: Project scaffold and builds

**Files:**
- Create: `settings.gradle`, `build.gradle`, `gradle.properties`, `gradlew`, `gradlew.bat`, `gradle/wrapper/*` (from fabric-example-mod 1.21.11)
- Create: `vcc-core/build.gradle`, `vcc-fabric-client/build.gradle`
- Create: `.github/workflows/build.yml`, `scripts/core-test-local.sh`, `.gitignore`

**Interfaces:**
- Produces: modules `:vcc-core` and `:vcc-fabric-client`; the client jar contains core's compiled classes directly (not jar-in-jar), so `java -cp vcc-fabric-client-<v>.jar dev.valeria.vcc.core.bridge.StdioBridge` works.

- [ ] **Step 1:** `settings.gradle`: plugin repos Fabric maven, mavenCentral, gradlePluginPortal; `include 'vcc-core', 'vcc-fabric-client'`; root name `vcc-toolkit`.
- [ ] **Step 2:** `vcc-core/build.gradle`: `java-library`, release 21, `compileOnly` and `testImplementation 'com.google.code.gson:gson:2.11.0'`, `testImplementation 'junit:junit:4.13.2'`.
- [ ] **Step 3:** `vcc-fabric-client/build.gradle`: the example mod's Loom setup (no `splitEnvironmentSourceSets`, client-only mod), `implementation project(':vcc-core')`, and `jar { from(project(':vcc-core').sourceSets.main.output) }`.
- [ ] **Step 4:** `scripts/core-test-local.sh` compiles core and its tests with `javac` against `/opt/gradle/lib/gson-2.10.jar`, `junit-4.13.2.jar`, `hamcrest-core-1.3.jar` and runs `org.junit.runner.JUnitCore` on every `*Test` class. Run it: `bash scripts/core-test-local.sh`. Expected: `OK (0 tests)`.
- [ ] **Step 5:** CI workflow: on push, Java 21 Temurin, `./gradlew build --no-daemon`, upload `vcc-fabric-client/build/libs/*.jar` and test reports. Use the action pins from the minecraft-ci-release skill.
- [ ] **Step 6:** Commit `chore: scaffold vcc-toolkit`.

### Task 2: Tool model and registry (core)

**Files:**
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/tools/{ToolDefinition,ToolResult,ToolHandler,ToolRegistry}.java`
- Test: `vcc-core/src/test/java/dev/valeria/vcc/core/tools/ToolRegistryTest.java`

**Interfaces:**
- Produces:
  - `record ToolDefinition(String name, String description, JsonObject inputSchema, boolean readOnly, boolean destructive)`
  - `final class ToolResult { static ToolResult text(String); static ToolResult image(byte[] png, String caption); static ToolResult error(String); JsonObject toJson(); boolean isError(); }`
  - `@FunctionalInterface interface ToolHandler { ToolResult call(JsonObject args) throws Exception; }`
  - `final class ToolRegistry { void register(ToolDefinition, ToolHandler); JsonArray listJson(); ToolResult call(String name, JsonObject args) throws UnknownToolException; }`

- [ ] **Step 1: Failing tests**
  - `registerDuplicateNameThrows`: second `register` with the same name throws `IllegalArgumentException`.
  - `listJsonCarriesAnnotations`: entry has `name`, `description`, `inputSchema`, and `annotations.readOnlyHint == true`, `annotations.destructiveHint == false` for a read-only tool.
  - `callRoutesToHandler`: returns the handler's text; `toJson()` gives `{"content":[{"type":"text","text":"hi"}],"isError":false}`.
  - `handlerExceptionBecomesErrorResult`: a handler throwing `IllegalStateException("boom")` gives `isError() == true` and text containing `boom`.
  - `unknownToolThrows`: `call("nope", ...)` throws `UnknownToolException`.
  - `imageResultHasBase64Png`: `image(bytes, "x")` content item has `type=image`, `mimeType=image/png`, base64 data equal to the input.
- [ ] **Step 2:** Run `bash scripts/core-test-local.sh`. Expected: failures (classes missing).
- [ ] **Step 3:** Implement. `ToolRegistry` keeps insertion order (`LinkedHashMap`).
- [ ] **Step 4:** Run the tests. Expected: all pass.
- [ ] **Step 5:** Commit `feat(core): tool registry`.

### Task 3: MCP protocol handler (core)

**Files:**
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/mcp/{McpProtocol,McpErrors,SafetyGate}.java`
- Test: `vcc-core/src/test/java/dev/valeria/vcc/core/mcp/McpProtocolTest.java`

**Interfaces:**
- Consumes: `ToolRegistry`.
- Produces:
  - `interface SafetyGate { Optional<String> blockReason(); }` (returns a reason while the emergency stop is on)
  - `final class McpProtocol { McpProtocol(ToolRegistry, SafetyGate, String serverName, String serverVersion, String instructions); Optional<JsonObject> handle(JsonObject message); static final List<String> LEGACY_VERSIONS = List.of("2025-11-25","2025-06-18","2025-03-26"); static final String MODERN_VERSION = "2026-07-28"; }`

- [ ] **Step 1: Failing tests**
  - `initializeEchoesSupportedLegacyVersion`: request version `2025-06-18` gets `result.protocolVersion == "2025-06-18"`, `result.capabilities.tools` present, `result.serverInfo.name == "vcc-fabric-client"`.
  - `initializeUnknownVersionGetsLatestLegacy`: `1999-01-01` gets `2025-11-25`.
  - `discoverListsAllVersions`: `server/discover` result has `resultType == "complete"`, `supportedVersions` equal to the three legacy versions plus `2026-07-28`, `ttlMs` and `cacheScope == "private"`.
  - `modernRequestGetsResultType`: `tools/list` with `_meta["io.modelcontextprotocol/protocolVersion"] = "2026-07-28"` has `resultType == "complete"` and `_meta["io.modelcontextprotocol/serverInfo"]`.
  - `unsupportedModernVersionIsError`: `_meta` version `2030-01-01` gives a JSON-RPC error whose `data.supported` lists the four versions. Look up the exact `UnsupportedProtocolVersionError` code in the 2026-07-28 schema with Context7 before writing the assertion.
  - `notificationGetsNoResponse`: `notifications/initialized` returns `Optional.empty()`.
  - `unknownMethodIs32601`, `missingMethodIs32600`, `unknownToolIs32602`.
  - `toolsCallBlockedWhenStopped`: gate reason "Emergency stop is on" gives a result with `isError == true` and that text.
  - `pingReturnsEmptyResult`.
- [ ] **Step 2:** Run tests. Expected: fail.
- [ ] **Step 3:** Implement `handle`. A message is modern when `params._meta` carries the protocol version key; otherwise legacy. Requests with an `id` always get a response; messages without an `id` are notifications.
- [ ] **Step 4:** Run tests. Expected: pass.
- [ ] **Step 5:** Commit `feat(core): dual-era MCP protocol`.

### Task 4: HTTP transport, token and port picking (core)

**Files:**
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/http/{McpHttpServer,PortPicker}.java`, `.../core/auth/TokenStore.java`
- Test: `.../http/McpHttpServerTest.java`, `.../http/PortPickerTest.java`, `.../auth/TokenStoreTest.java`

**Interfaces:**
- Consumes: `McpProtocol`.
- Produces:
  - `final class TokenStore { static TokenStore loadOrCreate(Path file) throws IOException; boolean matches(String candidate); Path file(); }`
  - `final class PortPicker { static int pick(int first, int lastInclusive) throws IOException; }` (first port free on loopback)
  - `final class McpHttpServer implements AutoCloseable { McpHttpServer(McpProtocol, TokenStore, int port); void start() throws IOException; int port(); void close(); }`

- [ ] **Step 1: Failing tests**
  - `TokenStoreTest.createsThenReuses`: first load writes a 43-char token; second load returns a store matching the same token; `matches("wrong")` false.
  - `PortPickerTest.skipsBusyPort`: with a `ServerSocket` bound on loopback port p, `pick(p, p+3)` returns a value other than p.
  - `McpHttpServerTest`:
    - `rejectsMissingToken` gets 401.
    - `rejectsForeignOrigin`: `Origin: http://evil.example` gets 403; `Origin: http://localhost` is accepted.
    - `initializeReturns200Json`: `Content-Type` starts with `application/json`, body `result.protocolVersion` present.
    - `notificationReturns202` with an empty body.
    - `getReturns405`.
    - `oversizeBodyReturns413` for a 1 MiB + 1 byte body.
    - `badJsonReturns400WithParseError`: error code -32700.
    - `headerBodyVersionMismatchReturns400`: header `MCP-Protocol-Version: 2026-07-28` with `_meta` version `2025-06-18`.
    - `bindsLoopbackOnly`: server address `isLoopbackAddress()`.
- [ ] **Step 2:** Run tests. Expected: fail.
- [ ] **Step 3:** Implement with `com.sun.net.httpserver.HttpServer` on `new InetSocketAddress(InetAddress.getLoopbackAddress(), port)`, a 4-thread executor, the single path `/mcp`. A missing `MCP-Protocol-Version` header is allowed (our own bridge may omit it); a mismatch is rejected.
- [ ] **Step 4:** Run tests. Expected: pass.
- [ ] **Step 5:** Commit `feat(core): loopback HTTP transport with token`.

### Task 5: Stdio bridge (core, library-free)

**Files:**
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/bridge/{StdioBridge,BridgeConfig}.java`
- Test: `.../bridge/StdioBridgeTest.java`

**Interfaces:**
- Consumes: the HTTP endpoint from Task 4 (black box).
- Produces:
  - `final class BridgeConfig { static BridgeConfig resolve(String[] args, Path home); int port(); Path tokenFile(); static void write(Path home, int port, Path tokenFile) throws IOException; }`. The file is `~/.vcc/bridge.json` holding `{"port":25710,"tokenFile":"<absolute path>"}`. Args `--port` and `--token-file` override it.
  - `final class StdioBridge { static void main(String[] args); static void run(BufferedReader in, PrintStream out, PrintStream log, BridgeConfig cfg); }`

- [ ] **Step 1: Failing tests** (against a real `McpHttpServer` on a free port)
  - `relaysRequestAsOneLine`: an `initialize` line in gives exactly one output line with the same `id`.
  - `notificationProducesNoOutput`.
  - `serverDownGivesErrorWithSameId`: with no server, request id `7` gives `{"jsonrpc":"2.0","id":7,"error":{"code":-32000,...}}` and a message telling Sean to start Minecraft.
  - `stringIdsSurvive`: id `"a-1"` is echoed as `"a-1"`.
  - `bridgeConfigReadsFileAndArgsOverride`.
- [ ] **Step 2:** Run. Expected: fail.
- [ ] **Step 3:** Implement with `java.net.http.HttpClient` only. The id for error replies comes from a regex over the raw line: `"id"\s*:\s*("(?:[^"\\]|\\.)*"|-?\d+)`. Write logs to the log stream only, never to stdout.
- [ ] **Step 4:** Run. Expected: pass.
- [ ] **Step 5:** Commit `feat(core): stdio bridge`.

### Task 6: Safety, confirmations, rate limit and operation log (core)

**Files:**
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/safety/{SafetyState,Confirmations,CommandPolicy,RateLimiter,OperationLog}.java`
- Test: one test class per file under `.../safety/`

**Interfaces:**
- Produces:
  - `final class SafetyState implements SafetyGate { void stop(String why); void resume(); boolean stopped(); void setTrust(boolean); boolean trust(); }` (trust resets to false on `resetSession()`)
  - `final class Confirmations { Pending create(String summary); boolean resolve(String id, boolean allow); record Pending(String id, String summary, CompletableFuture<Boolean> decision) {} }` (ids are 6 lowercase letters; anything unresolved after 60 s completes `false`)
  - `final class CommandPolicy { static String normalise(String raw); static boolean needsConfirmation(String normalised); }`. Commands that skip confirmation: `help`, `list`, `seed`, `locate`, `data get`, `time query`, `gamerule` with one argument, `scoreboard objectives list`, `tp`/`teleport @s` (needed for camera poses). Everything else needs it.
  - `final class RateLimiter { RateLimiter(int perSecond, Clock clock); boolean tryAcquire(); }`
  - `final class OperationLog { OperationLog(Path dir, Clock clock); void append(String tool, JsonObject args, String outcome); }` writes `ops-YYYY-MM-DD.jsonl`; any arg named `token` is replaced with `"***"`.
- [ ] **Step 1: Failing tests:** stop/resume toggles `blockReason()`; a confirmation resolves true and false, and times out to false with an injected short timeout; normalising strips one leading `/` and whitespace; `fill ...` needs confirmation, `seed` does not, `tp @s 1 2 3` does not, `tp Steve 1 2 3` does; the limiter allows 5 within one second and refuses the 6th, then allows again after the clock moves 1 s; log lines are valid JSON with `ts`, `tool`, `args`, `outcome` and never contain a token value.
- [ ] **Step 2:** Run. Expected: fail.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run. Expected: pass.
- [ ] **Step 5:** Commit `feat(core): safety layer`.

### Task 7: Pure helpers for world data (core)

**Files:**
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/world/{Box,ChunkCoverage,PaletteEncoder}.java`
- Test: matching test classes

**Interfaces:**
- Produces:
  - `record Box(int minX,int minY,int minZ,int maxX,int maxY,int maxZ) { static Box of(int x1,int y1,int z1,int x2,int y2,int z2); long volume(); void requireVolumeAtMost(long max); }` (sorted corners, inclusive; throws `IllegalArgumentException` with the volume and the limit)
  - `final class ChunkCoverage { static List<int[]> chunksOf(Box b); static String describeMissing(List<int[]> missing); }`
  - `final class PaletteEncoder { void add(String blockState); JsonObject toJson(Box b); }` output `{"box":[...],"palette":[...],"indices":[...]}` with indices in x, then z, then y order (y outermost)
- [ ] **Step 1: Failing tests:** corner sorting; 32,768 allowed and 32,769 rejected; chunk list for a box crossing chunk borders (`Box.of(-1,0,-1,16,0,16)` covers chunks x -1..1, z -1..1); palette deduplicates and keeps first-seen order; `describeMissing` lists chunk coordinates.
- [ ] **Step 2 to 5:** run (fail), implement, run (pass), commit `feat(core): world data helpers`.

### Task 8: Fabric client bootstrap

**Files:**
- Create: `vcc-fabric-client/src/main/resources/fabric.mod.json`
- Create: `vcc-fabric-client/src/main/java/dev/valeria/vcc/client/{VccClient,MainThreadCaller,VccCommands,VccKeys}.java`
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/thread/MainThreadCallerCore.java` with test `MainThreadCallerCoreTest.java`

**Interfaces:**
- Consumes: Tasks 2 to 7.
- Produces:
  - `final class MainThreadCallerCore { MainThreadCallerCore(Executor mainThread, Duration timeout); <T> T call(Callable<T> task) throws Exception; }` (throws `TimeoutException` after the timeout and leaves the caller free)
  - `VccClient implements ClientModInitializer`: builds paths `FabricLoader.getConfigDir()/vcc`, `TokenStore`, `OperationLog`, `SafetyState`, `ToolRegistry`; registers tools (Tasks 9 to 11), wrapping every handler so each call and its outcome is appended to `OperationLog`; starts `McpHttpServer` on `PortPicker.pick(25710, 25719)`; writes `BridgeConfig`; stops the server on `ClientLifecycleEvents.CLIENT_STOPPING`; calls `SafetyState.resetSession()` on join and disconnect.
  - Client commands under `/vcc`: `status` (port, stop state, trust state, token file path, never the token), `setup` (prints the Claude Code command and the Claude desktop config with absolute paths), `stop`, `resume`, `trust on|off`, `allow <id>`, `deny <id>`.
  - Emergency stop key, default `End`. Check the 1.21.11 `KeyMapping` category API in Fabric docs via Context7 before writing it.
- [ ] **Step 1:** Failing core test `MainThreadCallerCoreTest`: a task on a never-running executor times out after an injected 100 ms; a normal task returns its value.
- [ ] **Step 2:** Run. Expected: fail. Implement. Run. Expected: pass.
- [ ] **Step 3:** Write the client classes. `MainThreadCaller` wraps `Minecraft.getInstance()::execute` in `MainThreadCallerCore` with a 10 s timeout.
- [ ] **Step 4:** CI: `./gradlew build` passes, producing `vcc-fabric-client-0.1.0.jar`.
- [ ] **Step 5:** Commit `feat(client): bootstrap, commands and emergency stop`.

### Task 9: Read-only tools

**Files:**
- Create: `vcc-fabric-client/src/main/java/dev/valeria/vcc/client/tools/{StatusTool,PlayerTool,ReadBlocksTool,HeightmapTool,RecentMessagesTool,ToolSupport}.java`

**Interfaces:**
- Consumes: `MainThreadCaller`, `Box`, `ChunkCoverage`, `PaletteEncoder`.
- Produces: tools `vcc_status`, `get_player`, `read_blocks` (args `x1,y1,z1,x2,y2,z2`; max volume 32768), `get_heightmap` (args `x1,z1,x2,z2`; max 256 per side; per column `[topY, surfaceBlock, waterDepth]`, ignoring leaves), `recent_messages` (arg `limit` up to 100). `ToolSupport.requireWorld()` returns `ToolResult.error("Not in a world")` when `Minecraft.getInstance().level == null`.
- [ ] **Step 1:** Implement each tool. Block states serialise with `BlockStateParser.serialize`; check the 1.21.11 name. A box touching unloaded chunks returns `ChunkCoverage.describeMissing` as an error. Messages come from Fabric's `ClientReceiveMessageEvents` into a 100-line ring buffer, tagged `system` or `chat`.
- [ ] **Step 2:** CI build passes.
- [ ] **Step 3:** In-game check (Task 12 checklist items 4 to 8) on Sean's PC. Expected: each result matches what Sean sees (F3 coordinates, inventory, block names).
- [ ] **Step 4:** Commit `feat(client): read-only tools`.

### Task 10: `run_command` with confirmation

**Files:**
- Create: `vcc-fabric-client/src/main/java/dev/valeria/vcc/client/tools/RunCommandTool.java`
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/safety/FeedbackCollector.java` with test `FeedbackCollectorTest.java`

**Interfaces:**
- Consumes: `CommandPolicy`, `Confirmations`, `RateLimiter(5, clock)`, `OperationLog`, `SafetyState`.
- Produces:
  - `final class FeedbackCollector { void open(long nowMs, long windowMs); void offer(String text, boolean isSystem, long nowMs); List<String> close(); }` (keeps only system messages inside the window)
  - Tool `run_command` (args `command`, max 256 chars).
- [ ] **Step 1:** Failing test `FeedbackCollectorTest`: chat lines are dropped, system lines inside the window are kept, lines after the window are dropped.
- [ ] **Step 2:** Run (fail), implement, run (pass).
- [ ] **Step 3:** Implement the tool in this order: stop check, normalise, rate limit, then (when `needsConfirmation` and not trust) a chat prompt `[VCC] Claude wants to run: /<cmd>  [Allow] [Deny]` with click events running `/vcc allow <id>` and `/vcc deny <id>`, waiting up to 60 s. Then `getConnection().sendCommand(cmd)`, collect feedback for 1500 ms, return it, and log the outcome. Check the 1.21.11 `ClickEvent` and `Component` API with Context7 first.
- [ ] **Step 4:** In-game check: checklist items 9 to 11.
- [ ] **Step 5:** Commit `feat(client): run_command with confirmation`.

### Task 11: `take_screenshot`

**Files:**
- Create: `vcc-fabric-client/src/main/java/dev/valeria/vcc/client/tools/ScreenshotTool.java`
- Create: `vcc-core/src/main/java/dev/valeria/vcc/core/image/ImageSizing.java` with test `ImageSizingTest.java`

**Interfaces:**
- Produces:
  - `final class ImageSizing { static int[] fit(int w, int h, int maxSide); }`
  - Tool `take_screenshot`, args: optional `pose {x,y,z,yaw,pitch}`, `settleTicks` (default 20, max 200), `hideHud` (default true).
- [ ] **Step 1:** Failing test: `fit(2560,1440,1280)` gives `{1280,720}`; `fit(800,600,1280)` is unchanged.
- [ ] **Step 2:** Run (fail), implement, run (pass).
- [ ] **Step 3:** Implement the tool. With a pose: require operator level 2, send `tp @s x y z yaw pitch`, wait `settleTicks`. Then hide the HUD, wait 2 frames, capture the main render target with `Screenshot` (check the 1.21.11 callback signature with Context7), restore the HUD, scale with `ImageSizing.fit(…,1280)`, encode PNG, return `ToolResult.image`.
- [ ] **Step 4:** In-game check: checklist items 12 and 13.
- [ ] **Step 5:** Commit `feat(client): screenshots`.

### Task 12: Test session, skill v0, release

**Files:**
- Create: `docs/testing/stage1-checklist.md`, `skills/vcc-dev/SKILL.md`

- [ ] **Step 1:** Write the checklist with expected results:
  1. The jar loads, and the log shows the port and token file.
  2. `/vcc status` shows the port, stop off and trust off, and never the token.
  3. Claude connects through `/vcc setup` output.
  4. `vcc_status` matches F3.
  5. `get_player` matches the inventory.
  6. `read_blocks` on a 3×3×3 box matches F3 block names.
  7. `read_blocks` past the render distance names the missing chunks.
  8. `get_heightmap` over a hill gives plausible tops.
  9. `run_command seed` runs without a prompt and returns the seed.
  10. `run_command setblock ~ ~ ~ stone` asks Allow/Deny; Deny gives an error; Allow places the block.
  11. `/vcc stop`, and then every tool returns "Emergency stop is on" until `/vcc resume`.
  12. `take_screenshot` returns the view without the HUD.
  13. `take_screenshot` with a pose moves the camera and returns that view.
  14. `curl` with `Origin: http://evil.example` gets 403.
  15. The title screen gives "Not in a world".
- [ ] **Step 2:** Run the checklist with Sean. Record each result in the checklist file. Fix failures with superpowers:systematic-debugging.
- [ ] **Step 3:** Write the skill v0: setup, tools table with limits, safety rules, the confirmation flow, and lessons from the session.
- [ ] **Step 4:** Tag `v0.1.0` and give Sean the jar.
