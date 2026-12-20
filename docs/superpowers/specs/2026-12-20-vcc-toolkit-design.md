# VCC Development Toolkit: design

Date: 2026-12-20. Owner: Sean (Valeria SMP). Status: stage 1 detailed; later stages outlined.

## Intent

Let Claude work as a Minecraft development assistant inside Sean's game: read the
world and terrain, place schematics correctly on real terrain (castles, capture
points, arenas, 128×128 underground dungeons), inspect results with screenshots,
fix mistakes, and help build and test Valeria Combat Championships (VCC) gameplay
systems. Development tools stay separate from gameplay; players never need a
client mod to take part in VCC.

## Decisions (made with Sean)

| Topic | Decision |
|---|---|
| Game version | Minecraft Java 1.21.11, Fabric, Java 21, launched from the Modrinth app |
| Approach | Our own toolkit (option 1). WorldEdit is an optional integration, never rebuilt from scratch |
| Components | VCC Core (shared protocol, data, tool definitions), VCC Fabric Client, VCC Fabric Server, VCC Paper Plugin |
| Servers | Fabric and Paper; both server pieces expose the same tools to Claude |
| Where it runs | Sean's test world first, then Valeria, where Sean is owner and operator |
| Offline work | Claude may work on Valeria while Sean is offline (server-side entry point, later stage) |
| Process | Research first, ask design questions one at a time, build in stages, test each system, never claim untested work |
| Skill | A separate, living VCC development skill: tool docs, workflows, building, testing, lessons |

## Constraints

- Localhost-only, authenticated connection for the client. Never bypass server permissions.
- Confirmation before destructive operations; back up regions before edits; operation
  logs; an emergency stop.
- On multiplayer, edits go through authorised server commands or server-side tools
  (our server pieces, optionally WorldEdit), never direct client-side world changes.
- Large jobs run in batches under a per-tick time budget, with progress, cancel and undo.
- Command-based editing on servers is slow and lossy (Litematica sends at most 8
  commands per tick by default; Paper kicks past roughly 30 commands per second;
  chest and sign contents are lost). Big server-side work belongs in the server pieces.

## Architecture

```
Claude app ──(stdio)── VCC bridge (in the client jar) ──HTTP 127.0.0.1 + token──┐
Claude Code ───────────────────────────────HTTP 127.0.0.1 + token──────────────┤
                                                                                ▼
                                                         VCC Fabric Client (Sean's game)
                                                           │ single player: integrated server, direct edits
                                                           │ multiplayer: custom payload channel
                                                           ▼
                                        VCC Fabric Server  /  VCC Paper Plugin
                                           │ same tool set, op-only, batches, backups, undo
                                           └─ optional WorldEdit integration
                                           └─ later: authenticated remote entry point for offline work
Gameplay modules (capture points, relics, altars): separate add-ons on the server pieces.
```

- **VCC Core** is plain Java 21 with no Minecraft classes. It holds the MCP protocol
  handler, the tool registry and tool definitions, the HTTP transport, the stdio
  bridge, the token store, the operation log and (stage 3) the schematic readers,
  which output block-state strings each platform resolves itself. JSON uses Gson,
  which Minecraft and Paper both ship.
- **MCP protocol:** dual-era. It answers the legacy `initialize` handshake
  (2025-11-25, 2025-06-18, 2025-03-26) and the stateless 2026-07-28 style
  (`server/discover`, version in each request's `_meta`). The Claude desktop app only
  takes local stdio connectors, so the client jar doubles as a stdio bridge
  (`java -cp vcc-fabric-client.jar dev.valeria.vcc.core.bridge.StdioBridge`); Claude
  Code connects over HTTP directly.

## Stages

1. **Connection (this plan).** Core protocol and transport, client mod, read-only
   tools, commands with confirmation, screenshots, safety basics.
2. **Terrain intelligence.** Heightmaps, slope, water, caves, site scoring, placement
   coordinates and rotation.
3. **World editing in single player.** Schematic import (.schem, .litematic), batched
   clear/flatten/excavate/paste, foundations and transitions, backups and undo, progress.
4. **Server pieces.** Fabric server mod and Paper plugin with the same tools over the
   game connection, op-only, optional WorldEdit.
5. **Offline entry point on the server.** Off by default; TLS, long random key,
   IP allowlist, rate limits, separate permission.
6. **Gameplay modules** such as capture points, from Sean's prompts.

## Stage 1 details

Tools (names fixed; every tool returns MCP text content, screenshots return image content):

| Tool | Purpose | Limits |
|---|---|---|
| `vcc_status` | Connection, world type, player, dimension, position, facing, game mode, operator status, time, weather | read-only |
| `get_player` | Position, health, hunger, selected slot, inventory (item id + count per slot) | read-only |
| `read_blocks` | Block states in a box, as palette + indices | 32,768 blocks per call; loaded chunks only |
| `get_heightmap` | Per column: top solid y ignoring leaves, surface block, water depth | 256×256 per call; loaded chunks only |
| `run_command` | Run a command as Sean's player; return the feedback messages | destructive commands need an in-game Allow click unless trust mode is on; at most 5 per second |
| `take_screenshot` | PNG of the current view, HUD hidden; optional camera pose via `/tp` | longest side 1280 px |
| `recent_messages` | The last chat and system messages | 100 lines |

Safety in stage 1: bind 127.0.0.1 only; 256-bit token in `config/vcc/token` with a
constant-time check; reject requests whose `Origin` is present and not localhost;
1 MiB request limit; emergency stop (key and `/vcc stop`) that refuses every tool
until `/vcc resume`; per-day JSONL operation log in `config/vcc/logs/`; trust mode
(`/vcc trust on|off`) only lasts for the current world session and is off on join.

## Non-goals

- Rebuilding WorldEdit features.
- Client-side world edits on multiplayer.
- Anything players must install.

## Left to the builder

Internal class layout beyond the plan's interfaces, log message wording, and the
exact in-game chat styling.
