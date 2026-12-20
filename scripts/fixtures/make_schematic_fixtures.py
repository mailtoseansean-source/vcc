"""Writes schematic fixtures for vcc-core tests into vcc-core/src/test/resources/fixtures/.

Uses the minecraft-schematics skill's mcbuild.py (path in MCBUILD) plus nbtlib and litemapy.
expected_tiny.json lists every non-air block as [x, y, z, canonical_state].
"""
import json, os, sys
sys.path.insert(0, os.environ.get("MCBUILD", "/home/claude/out/minecraft-schematics/scripts"))
import mcbuild
from nbtlib import File, Compound, List, Int, Short, Byte, String, ByteArray, IntArray
from litemapy import Schematic, Region, BlockState

OUT = sys.argv[1]
DV = 4671  # an older data version on purpose: the game must upgrade it

b = mcbuild.Build(7, 5, 6)
b.fill((0, 0, 0), (6, 0, 5), "minecraft:stone")
b.set((6, 0, 5), "minecraft:air")                     # L-shaped footprint: one corner missing
b.walls((0, 1, 0), (5, 3, 4), "minecraft:cobblestone")
b.set((3, 1, 0), "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]")
b.set((3, 2, 0), "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]")
b.set((1, 1, 1), "minecraft:chest[facing=south,type=single,waterlogged=false]")
b.set((4, 4, 2), "minecraft:oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]")
b.save(os.path.join(OUT, "tiny.schem"), data_version=DV)
b.save(os.path.join(OUT, "tiny.litematic"), data_version=DV)
b.save(os.path.join(OUT, "tiny.nbt"), data_version=DV)

expected = [[x, y, z, mcbuild.canonical(s)] for (x, y, z), s in b.blocks()]
expected.sort()
json.dump({"size": [7, 5, 6], "dataVersion": DV, "blocks": expected}, open(os.path.join(OUT, "expected_tiny.json"), "w"))

# Sponge v3 by hand, with a chest block entity.
order = []
pal = {}
for y in range(5):
    for z in range(6):
        for x in range(7):
            s = mcbuild.canonical(b.get((x, y, z)))
            order.append(pal.setdefault(s, len(pal)))
data = mcbuild._encode_varints(order)
chest = Compound({"Pos": IntArray([1, 1, 1]), "Id": String("minecraft:chest"),
                  "Data": Compound({"Items": List[Compound]([Compound({"Slot": Byte(0), "id": String("minecraft:diamond"), "count": Int(3)})])})})
root = Compound({"Schematic": Compound({
    "Version": Int(3), "DataVersion": Int(DV), "Width": Short(7), "Height": Short(5), "Length": Short(6),
    "Offset": IntArray([0, 0, 0]),
    "Blocks": Compound({"Palette": Compound({String(k): Int(v) for k, v in pal.items()}),
                        "Data": ByteArray([v - 256 if v > 127 else v for v in data]),
                        "BlockEntities": List[Compound]([chest])}),
    "Entities": List[Compound]([Compound({"Id": String("minecraft:armor_stand"), "Pos": List[Int]([Int(0), Int(1), Int(0)])})]),
})})
File(root, root_name="").save(os.path.join(OUT, "tiny_v3.schem"), gzipped=True)

# Litematic with two regions; the second has a negative size (Litematica allows it).
r1 = Region(0, 0, 0, 3, 2, 2)
r1[0, 0, 0] = BlockState("minecraft:stone")
r1[2, 1, 1] = BlockState("minecraft:gold_block")
r2 = Region(10, 0, 5, -2, 1, -3)   # spans x 9..10, z 3..5
r2[0, 0, 0] = BlockState("minecraft:diamond_block")     # world (10, 0, 5)
r2[-1, 0, -2] = BlockState("minecraft:emerald_block")   # world (9, 0, 3)
s = Schematic(name="two", author="vcc", description="", regions={"a": r1, "b": r2}, mc_version=DV)
s.save(os.path.join(OUT, "two_regions.litematic"))
print("fixtures written to", OUT)
