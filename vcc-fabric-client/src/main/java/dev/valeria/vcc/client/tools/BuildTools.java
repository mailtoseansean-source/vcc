package dev.valeria.vcc.client.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.client.edit.Backups;
import dev.valeria.vcc.client.edit.EditEngine;
import dev.valeria.vcc.client.edit.EditJob;
import dev.valeria.vcc.client.edit.Placement;
import dev.valeria.vcc.client.edit.SchematicFiles;
import dev.valeria.vcc.client.edit.ServerCalls;
import dev.valeria.vcc.client.edit.TerrainSampler;
import dev.valeria.vcc.client.edit.Terraform;
import dev.valeria.vcc.client.edit.WorldAccess;
import dev.valeria.vcc.core.edit.Journal;
import dev.valeria.vcc.core.edit.Rotations;
import dev.valeria.vcc.core.schematic.Footprint;
import dev.valeria.vcc.core.schematic.Schematic;
import dev.valeria.vcc.core.terrain.BlendPlanner;
import dev.valeria.vcc.core.terrain.SiteScorer;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;
import dev.valeria.vcc.core.world.Box;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Tools for placing builds into the world naturally: schematics, site finding, placing with terrain blending, undo. */
public final class BuildTools {
    @FunctionalInterface
    public interface Registrar {
        void add(ToolDefinition def, ToolHandler handler);
    }

    public static final long MAX_EDIT_VOLUME = 256L * 384 * 256;
    private static final int WAIT_SECONDS = 45;

    private BuildTools() {}

    private static JsonObject schema(String json) {
        return ToolSupport.schema(json);
    }

    public static void register(VccContext ctx, Registrar r) {
        r.add(new ToolDefinition("list_schematics",
                "Schematic files Sean has (.litematic, .schem, .nbt) in .minecraft/schematics (Litematica), config/worldedit/schematics "
                        + "and config/vcc/schematics, with their folders and sizes in bytes.",
                schema("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"), true, false), args -> listSchematics());
        r.add(new ToolDefinition("inspect_schematic",
                "Reads one schematic: size, footprint area, ground layer (the layer that should sit on the ground), the gate (lowest "
                        + "outer door) and which side it's on, the most used blocks, block entities, entities (not pasted), data "
                        + "version, and block ids this game doesn't know. Also a top-down map of the footprint ('#' covered).",
                schema("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},\"required\":[\"name\"],\"additionalProperties\":false}"),
                true, false), args -> inspect(args));
        r.add(new ToolDefinition("find_sites",
                "Finds natural spots for a schematic (or a width x length rectangle) in a loaded area: scores every position and "
                        + "rotation by cut and fill, slope, water, caves, trees, being sunk in a dip, height above the surroundings "
                        + "(castles belong on raised ground) and whether the gate opens onto level or falling ground. Area defaults to "
                        + "a square around Sean (at most 256 per side, loaded chunks only). Returns the best few with baseY, rotation "
                        + "and reasons; pass one to place_build.",
                schema("""
                        {"type":"object","properties":{
                          "name":{"type":"string"},"width":{"type":"integer","minimum":1,"maximum":200},"length":{"type":"integer","minimum":1,"maximum":200},
                          "x1":{"type":"integer"},"z1":{"type":"integer"},"x2":{"type":"integer"},"z2":{"type":"integer"},
                          "rotations":{"type":"array","items":{"type":"integer","enum":[0,90,180,270]}},
                          "top":{"type":"integer","minimum":1,"maximum":10}},"additionalProperties":false}"""), true, false),
                args -> findSites(ctx, args));
        r.add(new ToolDefinition("place_build",
                "Places a schematic into the world so it looks like it belongs (single player, cheats on). In one undoable "
                        + "operation: backs up the area, clears trees and plants over the build, reshapes the ground (level under the "
                        + "build at baseY-1, easing back to the old terrain over a wobbly ring so there are no sheer cuts or floating "
                        + "corners), then pastes the build with chests, signs and banners intact. x,z: the north-west corner of the "
                        + "rotated build; baseY: where its ground layer goes (default from find_sites' scoring). foundation: 'earth' "
                        + "(default, a natural mound) or a block id for a stone plinth under the walls. Runs in batches; End stops it.",
                schema("""
                        {"type":"object","properties":{
                          "name":{"type":"string"},"x":{"type":"integer"},"z":{"type":"integer"},
                          "rotation":{"type":"integer","enum":[0,90,180,270]},"baseY":{"type":"integer"},
                          "foundation":{"type":"string"},"blendRadius":{"type":"integer","minimum":3,"maximum":24},
                          "blend":{"type":"boolean"},"includeAir":{"type":"boolean"}},
                         "required":["name","x","z"],"additionalProperties":false}"""), false, true),
                args -> placeBuild(ctx, args));
        r.add(new ToolDefinition("paste_schematic",
                "Pastes a schematic exactly, with no terrain work (single player, cheats on): x,y,z is the north-west bottom corner "
                        + "of the rotated build. includeAir (default false) also clears what's inside its box. Backed up; undo reverts it.",
                schema("""
                        {"type":"object","properties":{
                          "name":{"type":"string"},"x":{"type":"integer"},"y":{"type":"integer"},"z":{"type":"integer"},
                          "rotation":{"type":"integer","enum":[0,90,180,270]},"includeAir":{"type":"boolean"}},
                         "required":["name","x","y","z"],"additionalProperties":false}"""), false, true),
                args -> pasteSchematic(ctx, args));
        r.add(new ToolDefinition("fill_box",
                "Sets every block in a box (corners inclusive) to one block state, e.g. minecraft:air to clear or dig out a space "
                        + "underground, minecraft:stone to fill. Up to 256 x 384 x 256 blocks. Single player, cheats on; backed up first; "
                        + "undo reverts it. Neighbours aren't updated, so water next to a dug space doesn't flood in at once.",
                schema("""
                        {"type":"object","properties":{
                          "x1":{"type":"integer"},"y1":{"type":"integer"},"z1":{"type":"integer"},
                          "x2":{"type":"integer"},"y2":{"type":"integer"},"z2":{"type":"integer"},"block":{"type":"string"}},
                         "required":["x1","y1","z1","x2","y2","z2","block"],"additionalProperties":false}"""), false, true),
                args -> fillBox(ctx, args));
        r.add(new ToolDefinition("undo",
                "Puts back the area of one operation exactly as it was before (default: the newest one not yet undone). Works after "
                        + "a stopped or failed operation too. Changes Sean made there by hand since then are overwritten.",
                schema("{\"type\":\"object\",\"properties\":{\"op\":{\"type\":\"string\"}},\"additionalProperties\":false}"), false, true),
                args -> undo(ctx, args));
        r.add(new ToolDefinition("list_operations",
                "Edits made in this world (newest last): id, kind, box, status (running, done, cancelled, failed, undone) and summary, "
                        + "plus the edit that is running now with its progress.",
                schema("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"), true, false), args -> listOps(ctx));
        r.add(new ToolDefinition("job_status",
                "Waits up to 45 s for a running edit to finish and reports it. Use when place_build, paste_schematic or fill_box "
                        + "said the edit is still running.",
                schema("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"), true, false), args -> jobStatus());
        r.add(new ToolDefinition("inspect_build",
                "Screenshots of a build from its four corners and from above, to judge whether it sits naturally (creative or "
                        + "spectator; the player returns afterwards). Pass an operation id, or a box.",
                schema("""
                        {"type":"object","properties":{"op":{"type":"string"},
                          "x1":{"type":"integer"},"y1":{"type":"integer"},"z1":{"type":"integer"},
                          "x2":{"type":"integer"},"y2":{"type":"integer"},"z2":{"type":"integer"}},"additionalProperties":false}"""), false, false),
                args -> inspectBuild(ctx, args));
    }

    // ------------------------------------------------------------------ schematics
    private static ToolResult listSchematics() throws Exception {
        JsonObject o = new JsonObject();
        JsonArray folders = new JsonArray();
        for (Path p : SchematicFiles.folders()) folders.add(p.toString() + (Files.isDirectory(p) ? "" : " (missing)"));
        o.add("folders", folders);
        JsonArray files = new JsonArray();
        for (Path p : SchematicFiles.list()) {
            JsonObject f = new JsonObject();
            f.addProperty("name", p.getFileName().toString());
            f.addProperty("folder", p.getParent().toString());
            f.addProperty("bytes", Files.size(p));
            files.add(f);
        }
        o.add("schematics", files);
        return ToolResult.text(o.toString());
    }

    private static Schematic load(JsonObject args) throws Exception {
        if (!args.has("name")) throw new IllegalArgumentException("name is required");
        return SchematicFiles.load(SchematicFiles.find(args.get("name").getAsString()));
    }

    private static ToolResult inspect(JsonObject args) throws Exception {
        Schematic s = load(args);
        Footprint f = Footprint.of(s);
        JsonObject o = new JsonObject();
        o.addProperty("name", s.name());
        JsonArray size = new JsonArray();
        size.add(s.sizeX());
        size.add(s.sizeY());
        size.add(s.sizeZ());
        o.add("size", size);
        o.addProperty("footprintArea", f.area());
        o.addProperty("groundLayer", f.groundLayer());
        if (f.gate() != null) {
            JsonObject g = new JsonObject();
            g.addProperty("x", f.gate().x());
            g.addProperty("y", f.gate().y());
            g.addProperty("z", f.gate().z());
            g.addProperty("side", f.gate().side());
            o.add("gate", g);
        }
        JsonObject counts = new JsonObject();
        s.blockCounts().entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(15)
                .forEach(e -> counts.addProperty(e.getKey(), e.getValue()));
        o.add("topBlocks", counts);
        o.addProperty("blockEntities", s.blockEntities().size());
        o.addProperty("entitiesSkipped", s.entityCount());
        o.addProperty("dataVersion", s.dataVersion());
        JsonArray unknown = new JsonArray();
        Placement.unknownIds(s).forEach(unknown::add);
        o.add("unknownBlockIds", unknown);
        StringBuilder map = new StringBuilder();
        int step = Math.max(1, Math.max(s.sizeX(), s.sizeZ()) / 64);
        for (int z = 0; z < s.sizeZ(); z += step) {
            for (int x = 0; x < s.sizeX(); x += step) map.append(f.covers(x, z) ? '#' : '.');
            map.append('\n');
        }
        o.addProperty("footprintMap", "north is up, west is left" + (step > 1 ? ", 1 char = " + step + " blocks" : "") + "\n" + map);
        return ToolResult.text(o.toString());
    }

    private static boolean[][] rectangle(int w, int l) {
        boolean[][] m = new boolean[w][l];
        for (boolean[] row : m) java.util.Arrays.fill(row, true);
        return m;
    }

    // ------------------------------------------------------------------ sites
    private static ToolResult findSites(VccContext ctx, JsonObject args) throws Exception {
        boolean[][] mask;
        String gateSide = null;
        String label;
        if (args.has("name")) {
            Schematic s = load(args);
            Footprint f = Footprint.of(s);
            mask = f.mask();
            gateSide = f.gate() == null ? null : f.gate().side();
            label = s.name();
        } else {
            int w = ToolSupport.intArg(args, "width", 0, 1, 200), l = ToolSupport.intArg(args, "length", 0, 1, 200);
            if (w == 0 || l == 0) return ToolResult.error("Give a schematic name, or width and length.");
            mask = rectangle(w, l);
            label = w + "x" + l + " rectangle";
        }
        int[] rotations = {0, 90, 180, 270};
        if (args.has("rotations")) {
            JsonArray a = args.getAsJsonArray("rotations");
            rotations = new int[a.size()];
            for (int i = 0; i < a.size(); i++) rotations[i] = a.get(i).getAsInt();
        }
        int top = ToolSupport.intArg(args, "top", 5, 1, 10);
        boolean[][] fm = mask;
        int[] rots = rotations;
        String gs = gateSide;
        Object sampled = ctx.main.call(() -> {
            var noWorld = ToolSupport.requireWorld();
            if (noWorld.isPresent()) return noWorld.get();
            Minecraft mc = Minecraft.getInstance();
            int x1, z1, x2, z2;
            if (args.has("x1")) {
                x1 = ToolSupport.intArg(args, "x1");
                z1 = ToolSupport.intArg(args, "z1");
                x2 = ToolSupport.intArg(args, "x2");
                z2 = ToolSupport.intArg(args, "z2");
            } else {
                int half = Math.min(128, Math.max(32, mc.options.renderDistance().get() * 16 - 24));
                BlockPos p = mc.player.blockPosition();
                x1 = p.getX() - half;
                z1 = p.getZ() - half;
                x2 = p.getX() + half - 1;
                z2 = p.getZ() + half - 1;
            }
            Box area = Box.of(x1, 0, z1, x2, 0, z2);
            if (area.sizeX() > 256 || area.sizeZ() > 256) return ToolResult.error("The search area can be at most 256 x 256.");
            return TerrainSampler.sample(mc.level, area.minX(), area.minZ(), area.sizeX(), area.sizeZ());
        });
        if (sampled instanceof ToolResult err) return err;
        TerrainSampler.Sample sample = (TerrainSampler.Sample) sampled;
        Box area = Box.of(sample.grid.originX(), 0, sample.grid.originZ(), sample.grid.originX() + sample.grid.width() - 1, 0,
                sample.grid.originZ() + sample.grid.length() - 1);
        {
            int side = Math.max(fm.length, fm[0].length);
            int stride = Math.max(1, side / 6);
            List<SiteScorer.Candidate> found = SiteScorer.find(sample.grid, fm, gs, rots, stride, top);
            JsonObject o = new JsonObject();
            o.addProperty("build", label);
            o.addProperty("searched", area.minX() + "," + area.minZ() + " to " + area.maxX() + "," + area.maxZ());
            if (sample.unknownColumns > 0) o.addProperty("unloadedColumnsSkipped", sample.unknownColumns);
            if (sample.builtColumns > 0) o.addProperty("builtColumnsSkipped", sample.builtColumns);
            JsonArray list = new JsonArray();
            for (SiteScorer.Candidate c : found) {
                JsonObject j = new JsonObject();
                j.addProperty("x", c.x());
                j.addProperty("z", c.z());
                j.addProperty("baseY", c.baseY());
                j.addProperty("rotation", c.rotation());
                j.addProperty("score", c.score());
                j.addProperty("why", c.reasons());
                list.add(j);
            }
            o.add("candidates", list);
            o.addProperty("note", "Lower score is better. Pass x, z, rotation and baseY to place_build.");
            return found.isEmpty() ? ToolResult.error("No site fits in the loaded area. Try a bigger area or move Sean closer.") : ToolResult.text(o.toString());
        }
    }

    // ------------------------------------------------------------------ editing
    private static final String PAUSED = "Minecraft is paused (a menu is open, or it paused when Sean switched windows), and edits "
            + "only run while the game runs. Ask Sean to press F3+P in game (turns off pause on lost focus), then Esc.";

    private static void requireRunning(VccContext ctx) throws Exception {
        if (ctx.main.call(() -> Minecraft.getInstance().isPaused())) throw new IllegalStateException(PAUSED);
    }

    private static String waitFor(EditJob job, String doneText) throws Exception {
        try {
            EditJob.Result r = job.done().get(WAIT_SECONDS, TimeUnit.SECONDS);
            if (r.status() == Journal.Status.DONE) return doneText;
            throw new IllegalStateException(job.opId() + " " + r.status().name().toLowerCase(Locale.ROOT) + ": " + r.message());
        } catch (java.util.concurrent.TimeoutException e) {
            boolean paused = Minecraft.getInstance().isPaused();
            return job.opId() + " is still running (" + job.percent() + "%, " + job.phase() + "). Call job_status to wait for it."
                    + (paused ? " " + PAUSED : "");
        }
    }

    private static int intOr(JsonObject args, String key, int def) {
        return args.has(key) ? ToolSupport.intArg(args, key) : def;
    }

    private static BlockState parseBlock(String id) throws Exception {
        return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, id.trim(), false).blockState();
    }

    private static ToolResult placeBuild(VccContext ctx, JsonObject args) throws Exception {
        Schematic s = load(args);
        Footprint f = Footprint.of(s);
        int rot = intOr(args, "rotation", 0);
        int x = ToolSupport.intArg(args, "x"), z = ToolSupport.intArg(args, "z");
        boolean blend = ToolSupport.boolArg(args, "blend", true);
        boolean includeAir = ToolSupport.boolArg(args, "includeAir", false);
        int maxRadius = ToolSupport.intArg(args, "blendRadius", 12, 3, 24);
        String foundationName = args.has("foundation") ? args.get("foundation").getAsString() : "earth";
        BlockState foundation = foundationName.equalsIgnoreCase("earth") ? null : parseBlock(foundationName);
        boolean[][] rotated = Rotations.rotateMask(f.mask(), rot);
        int[] rs = Rotations.rotatedSize(s.sizeX(), s.sizeZ(), rot);
        int margin = blend ? BlendPlanner.reach(maxRadius) + 2 : 3;
        requireRunning(ctx);
        WorldAccess.Target t = ctx.main.call(WorldAccess::resolve);
        PlaceStart started = ServerCalls.call(t.server(), () -> {
            if (EditEngine.current() != null) return PlaceStart.error("Another edit (" + EditEngine.current().opId() + ") is still running. Wait with job_status.");
            TerrainSampler.Sample sample = TerrainSampler.sample(t.level(), x - margin, z - margin, rs[0] + 2 * margin, rs[1] + 2 * margin);
            if (sample.unknownColumns > 0) {
                String missing = WorldAccess.missingChunks(t.level(), Box.of(x - margin, 0, z - margin, x + rs[0] + margin - 1, 0, z + rs[1] + margin - 1));
                return PlaceStart.error(missing != null ? missing : "Part of the area isn't loaded.");
            }
            int baseY;
            if (args.has("baseY")) baseY = ToolSupport.intArg(args, "baseY");
            else {
                SiteScorer.Candidate c = SiteScorer.evaluate(sample.grid, f.mask(), f.gate() == null ? null : f.gate().side(), rot, x, z);
                if (c == null) return PlaceStart.error("Couldn't read the ground under the build.");
                baseY = c.baseY();
            }
            int bottomY = baseY - f.groundLayer();
            BlendPlanner.Plan plan = blend ? BlendPlanner.plan(sample.grid, rotated, x, z, baseY - 1, 3, maxRadius, System.nanoTime())
                    : new BlendPlanner.Plan(List.of(), 0, 0, 0, 0);
            int fx0 = x, fz0 = z;
            java.util.function.BiPredicate<Integer, Integer> near =
                    (wx, wz) -> wx >= fx0 - 2 && wz >= fz0 - 2 && wx < fx0 + rs[0] + 2 && wz < fz0 + rs[1] + 2;
            int[] xz = {x, z, x + rs[0] - 1, z + rs[1] - 1};
            int[] ys = Terraform.touchedY(sample, plan, near, xz);
            int lowY = bottomY, highY = bottomY + s.sizeY() - 1;
            if (ys != null) {
                lowY = Math.min(lowY, ys[0]);
                highY = Math.max(highY, ys[1]);
            }
            int minX = xz[0], minZ = xz[1], maxX = xz[2], maxZ = xz[3];
            Box box = Box.of(minX, lowY, minZ, maxX, highY, maxZ);
            if (box.volume() > MAX_EDIT_VOLUME) return PlaceStart.error("This placement would touch " + box.volume() + " blocks; the limit is " + MAX_EDIT_VOLUME + ".");
            ToolResult bad = WorldAccess.heightError(t.level(), box);
            if (bad != null) return PlaceStart.error(bad.firstText());
            Journal.Op op = t.journal().begin("place", t.level().dimension().identifier().toString(), box,
                    s.name() + " at " + x + " " + baseY + " " + z + " rotation " + rot);
            EditJob job;
            try {
            List<EditJob.Step> steps = new ArrayList<>(Backups.captureSteps(box, t.journal().backupDir(op.id())));
            steps.addAll(Terraform.steps(sample, plan,
                    (wx, wz) -> wx >= fx0 && wz >= fz0 && wx < fx0 + rs[0] && wz < fz0 + rs[1] && rotated[wx - fx0][wz - fz0], near, foundation));
            steps.addAll(Placement.pasteSteps(s, x, bottomY, z, rot, includeAir));
            job = new EditJob(op.id(), "placing " + s.name(), t.level(), t.journal(), steps);
            EditEngine.start(job);
            } catch (Exception e) {
                t.journal().finish(op.id(), Journal.Status.FAILED, 0);
                throw e;
            }
            StringBuilder b = new StringBuilder();
            b.append(op.id()).append(": placing ").append(s.name()).append(" with its ground layer at y=").append(baseY)
                    .append(", north-west corner ").append(x).append(' ').append(z).append(", rotation ").append(rot);
            if (f.gate() != null) b.append(", gate facing ").append(Rotations.rotateSide(f.gate().side(), rot));
            b.append(". Terrain: ").append(plan.raised()).append(" blocks raised (max ").append(plan.maxRaise()).append("), ")
                    .append(plan.lowered()).append(" cut (max ").append(plan.maxCut()).append(").");
            var unknown = Placement.unknownIds(s);
            if (!unknown.isEmpty()) b.append(" Unknown block ids (left as air unless the game upgrades them): ").append(unknown).append('.');
            if (s.entityCount() > 0) b.append(' ').append(s.entityCount()).append(" entities in the file were skipped.");
            if (sample.builtColumns > 0) b.append(' ').append(sample.builtColumns).append(" columns nearby hold player-made blocks; the terrain work left them alone.");
            return new PlaceStart(null, job, b.toString());
        });
        if (started.error() != null) return ToolResult.error(started.error());
        // Wait here, on the HTTP thread, so the server keeps ticking the job.
        EditJob job = started.job();
        return ToolResult.text(started.info() + "\n" + waitFor(job, job.opId() + " done. Check it with inspect_build {\"op\":\"" + job.opId() + "\"}."));
    }

    private record PlaceStart(String error, EditJob job, String info) {
        static PlaceStart error(String message) {
            return new PlaceStart(message, null, null);
        }
    }

    private static ToolResult pasteSchematic(VccContext ctx, JsonObject args) throws Exception {
        Schematic s = load(args);
        int rot = intOr(args, "rotation", 0);
        int x = ToolSupport.intArg(args, "x"), y = ToolSupport.intArg(args, "y"), z = ToolSupport.intArg(args, "z");
        boolean includeAir = ToolSupport.boolArg(args, "includeAir", false);
        int[] rs = Rotations.rotatedSize(s.sizeX(), s.sizeZ(), rot);
        Box box = Box.of(x, y, z, x + rs[0] - 1, y + s.sizeY() - 1, z + rs[1] - 1);
        return startEdit(ctx, "paste", box, s.name() + " at " + x + " " + y + " " + z + " rotation " + rot, "pasting " + s.name(),
                Placement.pasteSteps(s, x, y, z, rot, includeAir));
    }

    private static ToolResult fillBox(VccContext ctx, JsonObject args) throws Exception {
        Box box = Box.of(ToolSupport.intArg(args, "x1"), ToolSupport.intArg(args, "y1"), ToolSupport.intArg(args, "z1"),
                ToolSupport.intArg(args, "x2"), ToolSupport.intArg(args, "y2"), ToolSupport.intArg(args, "z2"));
        BlockState state = parseBlock(args.get("block").getAsString());
        List<EditJob.Step> steps = new ArrayList<>();
        for (var p : dev.valeria.vcc.core.edit.Pieces.split(box.sizeX(), box.sizeY(), box.sizeZ(), 32)) {
            steps.add(new EditJob.Step("fill", p.volume(), level -> {
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (int yy = p.y(); yy < p.y() + p.h(); yy++)
                    for (int zz = p.z(); zz < p.z() + p.l(); zz++)
                        for (int xx = p.x(); xx < p.x() + p.w(); xx++)
                            level.setBlock(pos.set(box.minX() + xx, box.minY() + yy, box.minZ() + zz), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
            }));
        }
        return startEdit(ctx, "fill", box, args.get("block").getAsString() + " in " + box, "filling", steps);
    }

    private static ToolResult startEdit(VccContext ctx, String kind, Box box, String summary, String label, List<EditJob.Step> work) throws Exception {
        if (box.volume() > MAX_EDIT_VOLUME) return ToolResult.error("The box holds " + box.volume() + " blocks; the limit is " + MAX_EDIT_VOLUME + ". Split it.");
        requireRunning(ctx);
        WorldAccess.Target t = ctx.main.call(WorldAccess::resolve);
        EditJob job = ServerCalls.call(t.server(), () -> {
            if (EditEngine.current() != null) throw new IllegalStateException("Another edit (" + EditEngine.current().opId() + ") is still running. Wait with job_status.");
            ToolResult bad = WorldAccess.heightError(t.level(), box);
            if (bad != null) throw new IllegalArgumentException(bad.firstText());
            String missing = WorldAccess.missingChunks(t.level(), box);
            if (missing != null) throw new IllegalArgumentException(missing);
            Journal.Op op = t.journal().begin(kind, t.level().dimension().identifier().toString(), box, summary);
            try {
                List<EditJob.Step> steps = new ArrayList<>(Backups.captureSteps(box, t.journal().backupDir(op.id())));
                steps.addAll(work);
                EditJob j = new EditJob(op.id(), label, t.level(), t.journal(), steps);
                EditEngine.start(j);
                return j;
            } catch (Exception e) {
                t.journal().finish(op.id(), Journal.Status.FAILED, 0);
                throw e;
            }
        });
        return ToolResult.text(waitFor(job, job.opId() + " done: " + summary + ". Undo with undo {\"op\":\"" + job.opId() + "\"}."));
    }

    private static ToolResult undo(VccContext ctx, JsonObject args) throws Exception {
        requireRunning(ctx);
        WorldAccess.Target t = ctx.main.call(WorldAccess::resolve);
        Journal.Op op = args.has("op") ? t.journal().get(args.get("op").getAsString()) : t.journal().lastUndoable();
        if (op == null) return ToolResult.error(args.has("op") ? "No operation " + args.get("op").getAsString() + " in this world." : "Nothing to undo.");
        if (op.status() == Journal.Status.UNDONE) return ToolResult.error(op.id() + " was already undone.");
        if (op.status() == Journal.Status.RUNNING) return ToolResult.error(op.id() + " is still running. Press End or wait, then undo.");
        if (!op.dimension().equals(ctx.main.call(() -> Minecraft.getInstance().level.dimension().identifier().toString())))
            return ToolResult.error(op.id() + " was made in " + op.dimension() + "; Sean needs to be in that dimension.");
        List<EditJob.Step> steps = Backups.restoreSteps(t.journal().backupDir(op.id()));
        EditJob job = ServerCalls.call(t.server(), () -> {
            String missing = WorldAccess.missingChunks(t.level(), op.box());
            if (missing != null) throw new IllegalArgumentException(missing);
            EditJob j = new EditJob(op.id(), "undoing " + op.id(), t.level(), t.journal(), steps, true);
            EditEngine.start(j);
            return j;
        });
        return ToolResult.text(waitFor(job, op.id() + " undone: the area is back to how it was before (" + op.summary()
                + "). Anything Sean changed there by hand since then was overwritten too."));
    }

    private static ToolResult listOps(VccContext ctx) throws Exception {
        WorldAccess.Target t = ctx.main.call(WorldAccess::resolve);
        JsonArray arr = new JsonArray();
        for (Journal.Op op : t.journal().list()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", op.id());
            o.addProperty("kind", op.kind());
            o.addProperty("status", op.status().name().toLowerCase(Locale.ROOT));
            o.addProperty("box", op.box().toString());
            o.addProperty("summary", op.summary());
            o.addProperty("created", op.created());
            arr.add(o);
        }
        JsonObject out = new JsonObject();
        out.add("operations", arr);
        EditJob running = EditEngine.current();
        if (running != null) out.addProperty("running", running.opId() + " " + running.percent() + "% (" + running.phase() + ")");
        return ToolResult.text(out.toString());
    }

    private static ToolResult jobStatus() throws Exception {
        EditJob job = EditEngine.current();
        if (job == null) return ToolResult.text("No edit is running. list_operations shows how the last ones ended.");
        return ToolResult.text(waitFor(job, job.opId() + " done."));
    }

    private static ToolResult inspectBuild(VccContext ctx, JsonObject args) throws Exception {
        Box box;
        if (args.has("op")) {
            WorldAccess.Target t = ctx.main.call(WorldAccess::resolve);
            Journal.Op op = t.journal().get(args.get("op").getAsString());
            if (op == null) return ToolResult.error("No operation " + args.get("op").getAsString());
            box = op.box();
        } else if (args.has("x1")) {
            box = Box.of(ToolSupport.intArg(args, "x1"), ToolSupport.intArg(args, "y1"), ToolSupport.intArg(args, "z1"),
                    ToolSupport.intArg(args, "x2"), ToolSupport.intArg(args, "y2"), ToolSupport.intArg(args, "z2"));
        } else {
            return ToolResult.error("Pass op, or x1..z2.");
        }
        double cx = (box.minX() + box.maxX() + 1) / 2.0, cz = (box.minZ() + box.maxZ() + 1) / 2.0;
        double cy = box.minY() + box.sizeY() * 0.35;
        double span = Math.max(box.sizeX(), box.sizeZ());
        double d = span * 0.75 + 12;
        double h = box.maxY() + Math.max(6, box.sizeY() * 0.5);
        List<ScreenshotTool.Pose> poses = new ArrayList<>();
        List<String> captions = new ArrayList<>();
        int[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        String[] names = {"from the north-west", "from the north-east", "from the south-east", "from the south-west"};
        for (int i = 0; i < 4; i++) {
            double px = cx + corners[i][0] * d * 0.7071, pz = cz + corners[i][1] * d * 0.7071;
            poses.add(ScreenshotTool.Pose.lookingAt(px, h, pz, cx, cy, cz));
            captions.add(names[i]);
        }
        poses.add(new ScreenshotTool.Pose(cx, box.maxY() + span + 10, cz + 0.01, 180, 90));
        captions.add("from above (north is up)");
        return ScreenshotTool.capture(ctx, poses, captions, 20, true, true, true,
                "5 views of " + box + ". Look for floating blocks, sheer cuts, buried doors, straight terrain edges and trees in walls.");
    }
}
