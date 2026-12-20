# Stage 1 in-game checklist

Run with Sean on his own test world (Minecraft 1.21.11, Fabric, creative). Record each result here.
Nothing in this list has been run yet. CI only proves the mod compiles and the core tests pass.

| # | Check | Expected | Result |
|---|---|---|---|
| 1 | Launch with the jar and Fabric API | Log line `[VCC] listening on 127.0.0.1:25710 (token file ..., bridge jar ...)` | not run |
| 2 | `/vcc status` | Shows version, port, stop off, trust off, token file path; never the token | not run |
| 3 | `/vcc setup`, add the snippet to the Claude app, restart it | Claude lists 7 tools: vcc_status, get_player, read_blocks, get_heightmap, recent_messages, run_command, take_screenshot | not run |
| 4 | `vcc_status` | inWorld true, mode, dimension, game mode and render distance match the game | not run |
| 5 | `get_player` | position and block position match F3; inventory matches the hotbar; lookingAt matches the targeted block | not run |
| 6 | `read_blocks` on a 3x3x3 box at the player's feet | Palette names match F3's targeted block names | not run |
| 7 | `read_blocks` past the render distance | Error naming the unloaded chunks; no air reported | not run |
| 8 | `get_heightmap` over a hill and a lake | groundY values rise over the hill; waterDepth > 0 over the lake | not run |
| 9 | `run_command` `seed` | Runs with no prompt; returns `Seed: [...]` | not run |
| 10 | `run_command` `setblock ~ ~ ~ stone` | Allow/Deny prompt in chat. Deny: error, no block. Allow: block placed, feedback "Changed the block" | not run |
| 10b | `run_command` `vcc resume` | Refused as a client-side command | not run |
| 11 | End key in game, End key with the pause menu open, `/vcc stop` with chat open; then any tool | Each one turns the stop on; every tool returns "Emergency stop is on" until `/vcc resume` | not run |
| 11b | `/vcc trust on`, then click nothing and wait 30 s, then `/vcc trust confirm <old code>` | "Wrong or expired code"; trust stays off | not run |
| 11c | `run_command` `say §6hi` | Refused before sending; Sean stays connected | not run |
| 12 | `take_screenshot` with the pause menu open, then after F3+P and Esc | First: error naming PauseScreen and F3+P. Then: PNG of the view with no HUD, at most 1280 px wide | not run |
| 13 | `take_screenshot` with a pose 20 blocks up looking down (creative); then the same in survival | Creative: view from the pose, player returns afterwards. Survival: refused, player doesn't move | not run |
| 14 | `curl -H "Origin: http://evil.example" -X POST http://127.0.0.1:25710/mcp` | 403 | not run |
| 15 | Any tool on the title screen | "Not in a world" error within 10 s | not run |
