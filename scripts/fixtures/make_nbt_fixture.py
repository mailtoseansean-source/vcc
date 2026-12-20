"""Writes vcc-core/src/test/resources/fixtures/all_tags.nbt (gzip) with every NBT tag type, using nbtlib."""
import sys
from nbtlib import File, Compound, List, Byte, Short, Int, Long, Float, Double, String, ByteArray, IntArray, LongArray

out = sys.argv[1]
root = Compound({
    "byte": Byte(-5), "short": Short(1234), "int": Int(-123456), "long": Long(9007199254740993),
    "float": Float(1.5), "double": Double(-2.25), "string": String("héllo §6 wörld"),
    "bytes": ByteArray([1, -2, 3]), "ints": IntArray([7, -8]), "longs": LongArray([1, -1, 2**62]),
    "list": List[Int]([1, 2, 3]), "empty": List[Compound]([]),
    "compounds": List[Compound]([Compound({"a": Int(1)}), Compound({"b": String("x")})]),
    "nested": Compound({"deep": Compound({"v": Short(7)})}),
})
File(root, root_name="root").save(out, gzipped=True)
print("wrote", out)
