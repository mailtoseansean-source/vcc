"""Test castle for the VCC placement tools: curtain wall, four towers, gatehouse facing north, keep, courtyard path.
Ground layer is y=0 (a cobble/andesite plinth). Gate: double oak door on the north side."""
import math, os, sys
sys.path.insert(0, "/home/claude/out/minecraft-schematics/scripts")
import mcbuild

W, H, L = 31, 24, 27
b = mcbuild.Build(W, H, L)

# palette roles
WALL = "minecraft:stone_bricks"           # primary
MOSSY = "minecraft:mossy_stone_bricks"    # gradient dark, low and in corners
CRACK = "minecraft:cracked_stone_bricks"  # gradient mid
PLINTH = "minecraft:cobblestone"          # base
PLINTH2 = "minecraft:andesite"
TRIM = "minecraft:polished_andesite"      # secondary: string courses and window frames
ROOF = "spruce"                           # roofs
WALLTOP = "minecraft:stone_brick_wall"
SLAB = "minecraft:stone_brick_slab[type=bottom,waterlogged=false]"

def h(x, y, z):
    v = (x * 73856093) ^ (y * 19349663) ^ (z * 83492791)
    return ((v >> 7) & 1023) / 1023.0

def wall_block(x, y, z, height):
    """Stone bricks weathering toward the base: mossy and cracked clusters low down."""
    n = (h(x // 2, y // 2, z // 2) + h(x, y, z)) / 2
    low = 1 - min(1, y / max(1, height * 0.45))
    if n < 0.18 + 0.35 * low:
        return MOSSY if n < 0.1 + 0.25 * low else CRACK
    return WALL

def plinth(x, z):
    b.set((x, 0, z), PLINTH2 if h(x, 0, z) > 0.62 else PLINTH)

# ---- shape: curtain wall ring, 2 thick, x 3..27, z 3..23, up to y 8
WX0, WX1, WZ0, WZ1, WTOP = 4, 26, 4, 22, 8  # towers (radius 4) fit inside the box
def on_ring(x, z, inset):
    return (x in (WX0 + inset, WX1 - inset) and WZ0 + inset <= z <= WZ1 - inset) or \
           (z in (WZ0 + inset, WZ1 - inset) and WX0 + inset <= x <= WX1 - inset)

for x in range(WX0, WX1 + 1):
    for z in range(WZ0, WZ1 + 1):
        if on_ring(x, z, 0) or on_ring(x, z, 1):
            plinth(x, z)
            for y in range(1, WTOP + 1):
                b.set((x, y, z), wall_block(x, y, z, WTOP))
            if on_ring(x, z, 0):  # crenellations on the outer face
                if (x + z) % 2 == 0:
                    b.set((x, WTOP + 1, z), WALLTOP)
            else:
                b.set((x, WTOP + 1, z), "minecraft:air")
# plinth widened one block outside the wall (a battered base)
for x in range(WX0 - 1, WX1 + 2):
    for z in range(WZ0 - 1, WZ1 + 2):
        if (x in (WX0 - 1, WX1 + 1) and WZ0 - 1 <= z <= WZ1 + 1) or (z in (WZ0 - 1, WZ1 + 1) and WX0 - 1 <= x <= WX1 + 1):
            plinth(x, z)
# string course of trim at y=5 on the outer face
for x in range(WX0, WX1 + 1):
    for z in range(WZ0, WZ1 + 1):
        if on_ring(x, z, 0) and (x + z) % 7 != 0:
            b.set((x, 5, z), TRIM)

# ---- corner towers: octagonal, radius 3.5, up to y 12, hollow
def tower(cx, cz, top):
    for x in range(cx - 4, cx + 5):
        for z in range(cz - 4, cz + 5):
            dx, dz = abs(x - cx), abs(z - cz)
            if dx + dz > 6 or max(dx, dz) > 4:
                continue
            outer = dx + dz >= 5 or max(dx, dz) == 4
            if not (0 <= x < W and 0 <= z < L):
                continue
            plinth(x, z)
            for y in range(1, top + 1):
                b.set((x, y, z), wall_block(x, y, z, top) if outer else ("minecraft:spruce_planks" if y in (5, 9) else "minecraft:air"))
            if outer:
                b.set((x, top + 1, z), WALLTOP if (x + z) % 2 == 0 else "minecraft:air")
                if (x + z) % 2 == 0:
                    b.set((x, top + 1, z), WALLTOP)
            else:
                b.set((x, top, z), "minecraft:spruce_planks")
    # arrow slits
    for (sx, sz) in ((cx, cz - 4), (cx, cz + 4), (cx - 4, cz), (cx + 4, cz)):
        if 0 <= sx < W and 0 <= sz < L:
            for y in (3, 7, 10):
                b.set((sx, y, sz), "minecraft:air")
    b.set((cx, top + 1, cz), "minecraft:lantern[hanging=false,waterlogged=false]")

for (cx, cz) in ((WX0, WZ0), (WX1, WZ0), (WX0, WZ1), (WX1, WZ1)):
    tower(cx, cz, 12)

# ---- gatehouse on the north wall: x 11..20, z 1..6, up to y 11, arch x 15..16 y 1..4
GX0, GX1, GZ0, GZ1, GTOP = 11, 20, 1, 6, 11
for x in range(GX0, GX1 + 1):
    for z in range(GZ0, GZ1 + 1):
        plinth(x, z)
        shell = x in (GX0, GX1) or z in (GZ0, GZ1)
        for y in range(1, GTOP + 1):
            b.set((x, y, z), wall_block(x, y, z, GTOP) if shell or y in (5, GTOP) else "minecraft:air")
        if shell:
            b.set((x, GTOP + 1, z), WALLTOP if (x + z) % 2 == 0 else "minecraft:air")
for x in (GX0 - 1, GX1 + 1):          # plinth flare beside the gatehouse
    for z in range(GZ0 - 1, GZ1 + 1):
        plinth(x, z)
for x in range(GX0, GX1 + 1):
    plinth(x, GZ0 - 1)
# arch passage through the gatehouse and the wall behind it
for x in (14, 15, 16, 17):
    for z in range(GZ0, WZ0 + 2):
        for y in range(1, 5 if x in (15, 16) else 4):
            b.set((x, y, z), "minecraft:air")
        b.set((x, 0, z), "minecraft:gravel" if h(x, 0, z) > 0.5 else "minecraft:coarse_dirt")
for x in (14, 17):                    # arch shoulders
    for z in range(GZ0, WZ0 + 2):
        b.set((x, 4, z), "minecraft:stone_brick_stairs[facing=%s,half=top,shape=straight,waterlogged=false]" % ("east" if x == 14 else "west"))
# double door, recessed one block into the gatehouse
b.set((15, 1, 2), "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]")
b.set((15, 2, 2), "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]")
b.set((16, 1, 2), "minecraft:oak_door[facing=north,half=lower,hinge=right,open=false,powered=false]")
b.set((16, 2, 2), "minecraft:oak_door[facing=north,half=upper,hinge=right,open=false,powered=false]")
for x in (14, 17):
    b.set((x, 1, 2), TRIM); b.set((x, 2, 2), TRIM); b.set((x, 3, 2), TRIM)
for x in (15, 16):
    b.set((x, 3, 2), "minecraft:oak_planks"); b.set((x, 4, 2), TRIM)
b.set((15, 4, 1), "minecraft:lantern[hanging=true,waterlogged=false]")
b.set((16, 4, 1), "minecraft:lantern[hanging=true,waterlogged=false]")
b.set((15, 5, 1), WALL); b.set((16, 5, 1), WALL)

# ---- keep: x 10..20, z 13..21, walls to y 12, spruce gable roof along x
KX0, KX1, KZ0, KZ1, KTOP = 10, 20, 13, 21, 12
for x in range(KX0, KX1 + 1):
    for z in range(KZ0, KZ1 + 1):
        plinth(x, z)
        shell = x in (KX0, KX1) or z in (KZ0, KZ1)
        for y in range(1, KTOP + 1):
            if shell:
                b.set((x, y, z), wall_block(x, y, z, KTOP))
            elif y in (6,):
                b.set((x, y, z), "minecraft:spruce_planks")
        if not shell:
            b.set((x, 0, z), "minecraft:spruce_planks")
# corner buttresses / quoins in trim
for (x, z) in ((KX0, KZ0), (KX1, KZ0), (KX0, KZ1), (KX1, KZ1)):
    for y in range(1, KTOP + 1):
        b.set((x, y, z), TRIM if y % 2 else WALL)
# windows: panes set one block in, sills under
for y in (3, 8):
    for x in (12, 18):
        for z in (KZ0, KZ1):
            b.set((x, y, z), "minecraft:glass_pane"); b.set((x, y + 1, z), "minecraft:glass_pane")
    for z in (15, 19):
        for x in (KX0, KX1):
            b.set((x, y, z), "minecraft:glass_pane"); b.set((x, y + 1, z), "minecraft:glass_pane")
# keep door, north face, centred
b.set((15, 1, KZ0), "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]")
b.set((15, 2, KZ0), "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]")
b.set((15, 3, KZ0), TRIM)
b.set((14, 3, KZ0 - 1), "minecraft:lantern[hanging=false,waterlogged=false]") if False else None
# gable roof: ridge along x over z 13..21 (9 wide -> 5 rows), 1-block eave
for i in range(5):
    y = KTOP + 1 + i
    for x in range(KX0 - 1, KX1 + 2):
        zn, zs = KZ0 - 1 + i, KZ1 + 1 - i
        if zn < zs:
            b.set((x, y, zn), "minecraft:spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]")
            b.set((x, y, zs), "minecraft:spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]")
            for z in range(zn + 1, zs):
                if x in (KX0, KX1):
                    b.set((x, y, z), wall_block(x, y, z, KTOP + 5))
        else:
            b.set((x, y, zn), "minecraft:spruce_slab[type=bottom,waterlogged=false]")
# gable ends filled between each row's stairs (already done above with wall_block); a chimney-ish turret on the ridge
for y in range(KTOP + 1, KTOP + 8):
    b.set((KX1 - 2, y, 17), WALL if y < KTOP + 7 else WALLTOP)

# ---- courtyard path from the gate to the keep door
for z in range(WZ0 + 2, KZ0):
    for x in (14, 15, 16):
        b.set((x, 0, z), "minecraft:gravel" if h(x, 0, z) > 0.55 else "minecraft:coarse_dirt")
# wall walk: slabs on the inner ring top
for x in range(WX0, WX1 + 1):
    for z in range(WZ0, WZ1 + 1):
        if on_ring(x, z, 1) and b.get((x, WTOP, z)) != "minecraft:air":
            b.set((x, WTOP + 1, z), SLAB) if False else None

# ---- keep articulation: string course, pilasters, door surround, window sills
for x in range(KX0, KX1 + 1):
    for z in range(KZ0, KZ1 + 1):
        if (x in (KX0, KX1) or z in (KZ0, KZ1)) and b.get((x, 6, z)) not in ("minecraft:glass_pane",):
            b.set((x, 6, z), TRIM)
for (x, z) in ((KX0 - 1, 17), (KX1 + 1, 17), (15, KZ1 + 1), (12, KZ1 + 1), (18, KZ1 + 1), (KX0 - 1, 14), (KX0 - 1, 20), (KX1 + 1, 14), (KX1 + 1, 20)):
    plinth(x, z)
    for y in range(1, KTOP):
        b.set((x, y, z), TRIM if y in (1, 6) else WALL)
    b.set((x, KTOP, z), "minecraft:stone_brick_slab[type=bottom,waterlogged=false]")
for y in range(1, 5):
    for x in (14, 16):
        b.set((x, y, KZ0 - 1), TRIM if y < 4 else WALL)
b.set((15, 4, KZ0 - 1), "minecraft:stone_brick_stairs[facing=south,half=top,shape=straight,waterlogged=false]")
b.set((15, 3, KZ0 - 1), "minecraft:lantern[hanging=true,waterlogged=false]")
for x in (12, 18):
    b.set((x, 2, KZ0 - 1), "minecraft:stone_brick_stairs[facing=south,half=top,shape=straight,waterlogged=false]")
    b.set((x, 2, KZ1 + 1), "minecraft:stone_brick_stairs[facing=north,half=top,shape=straight,waterlogged=false]")
    b.set((x, 7, KZ0 - 1), "minecraft:stone_brick_stairs[facing=south,half=top,shape=straight,waterlogged=false]")
for z in (15, 19):
    b.set((KX0 - 1, 2, z), "minecraft:stone_brick_stairs[facing=east,half=top,shape=straight,waterlogged=false]")
    b.set((KX1 + 1, 2, z), "minecraft:stone_brick_stairs[facing=west,half=top,shape=straight,waterlogged=false]")

b.fix_stair_shapes()
b.fix_connections()
DV = 4671  # Java 1.21.11 (minecraft.wiki: Data version page and the 1.21.11 page agree)
b.save("vcc_test_castle.litematic", data_version=DV, name="VCC test castle", author="Claude for Sean")
b.save("vcc_test_castle.schem", data_version=DV, name="VCC test castle")
print(sorted(b.counts().items(), key=lambda kv: -kv[1])[:12])
