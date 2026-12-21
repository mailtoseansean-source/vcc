# Fabric mods and Paper plugins

## Standards (Sean's rulebook)

- Minecraft Java 1.21.11. Fabric for client and dev tools; Paper 1.21.11 for the tournament server.
- Java 21, Gradle with each project's wrapper.
- Complete working systems, never isolated snippets. Code split into managers, listeners, commands, services and
  utilities.
- Few dependencies. Server TPS and memory in mind from the first design.
- The current official API for 1.21.11. No deprecated API when a modern one exists.
- Custom content configurable where practical.
- Development tools separate from tournament gameplay. Paper players never need a client mod.
- Done means compiled, loaded, tested in Minecraft, console clean (testing.md).

## The VCC repo

`mailtoseansean-source/vcc` (public). Branch `vcc-stage1` holds the code; `main` holds only the first docs commit.

| Module | What it is |
|---|---|
| `vcc-core` | Plain Java 21, no Minecraft classes: MCP protocol, HTTP transport, stdio bridge, token store, safety, op journal, schematic readers, terrain scoring and blending. Unit tests |
| `vcc-fabric-client` | The client mod (Loom, Mojang mappings). Bundles vcc-core, so the jar doubles as the stdio bridge |
| `vcc-desktop-extension` | Node MCP bundle (`.mcpb`) for the Claude app |
| planned | Fabric server mod, Paper plugin (same tools over the game connection, op-only), offline entry point |

Design and decisions: `docs/superpowers/specs/`, `docs/superpowers/decisions/`, `docs/superpowers/plans/`.
In-game checklist: `docs/testing/stage1-checklist.md`.

Versions in `gradle.properties` (stage 1): loader 0.20.1, Loom 1.20-SNAPSHOT (`fabric-loom-remap` plugin),
Fabric API 0.141.7+1.21.11, mod version 0.2.0. Check current ones with Context7 before upgrading.

## Build routes

| Route | Status (2026-12-20) | How |
|---|---|---|
| VCC workbench on Sean's PC | works: first real build 2026-12-21 | `gradle_run {project, tasks}` for projects in `VCC\plugins`, `VCC\mods`, `VCC\source`. Java 21 forced through `JAVA_HOME`, always `--no-daemon`, 20 min limit. Outputs land in `VCC\builds\<project>\<version>-<time>` and `VCC\test-results` |
| Shell on Sean's PC | not available | The chat's shell tool never came back; the workbench replaces it |
| GitHub Actions | works | `.github/workflows/build.yml`: JDK 25 runs Gradle, release 21. Only `vcc-stage1` updates the `dev` pre-release Sean runs; every other branch publishes `build-<branch>`. Work on `dev/*` branches |
| Cloud workspace | partial | `scripts/core-test-local.sh` runs the vcc-core tests with `javac`. Can't download Minecraft or Fabric |

CI logs: `gh run view <id> --log`. `gh release ...` fails here (GraphQL is blocked): use the REST API, e.g.
`gh api repos/mailtoseansean-source/vcc/releases` and
`gh api -H "Accept: application/octet-stream" repos/<owner>/<repo>/releases/assets/<id> > file.jar`.
Artifact zips can't be downloaded into the cloud workspace; release assets can.

Workbench tests run here without Maven: `bash scripts/workbench-test-local.sh`. For an end-to-end check, download the
CI jar and pipe JSON-RPC lines into `java -jar vcc-workbench-<v>.jar --root <dir> --java21 <jdk> --allow-any-parent`.
The `[probe]` step (commit message containing `[probe]`) prints exact 1.21.11 signatures from Loom's mapped jars.

## 1.21.11 API notes (Mojang names)

- `Identifier` (was `ResourceLocation`), `KeyMapping.Category`, `PermissionSet` for permission checks, async
  `Screenshot.takeScreenshot(target, consumer)`.
- Run the probe before guessing a signature.

## Paper plugins

No Paper project exists yet and nothing here is verified. Before the first one:

1. Context7: Paper's current docs for a 1.21.11 plugin project (Gradle setup, `paper-plugin.yml` or `plugin.yml`,
   the dev bundle, a test-server Gradle task), and the Adventure API for text.
2. Ask Sean where the project lives (same repo as a module, or its own repo).
3. Build a test server route before writing features: server start, plugin load, console log readable by Claude.
