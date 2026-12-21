"""Draw a VCC read_blocks or get_heightmap result as text.

Usage: python3 view_blocks.py result.json      (or pipe the JSON on stdin)

read_blocks:
  - a box one block thick in x or z prints a vertical cross-section, top row = highest y
  - any other box prints one top-down map per y layer (north up, west left)
get_heightmap:
  - one row or one column prints a profile: coordinate, ground y, surface block, water depth
  - an area prints ground y relative to the lowest column, one character per column (0-9, then a-z)
"""
import json
import string
import sys

CHARS = string.ascii_letters + string.digits + "#%&*+=?@"


def short_name(state):
    name = state.split("[")[0].replace("minecraft:", "")
    return name


def legend(palette):
    # air always prints as '.', everything else gets its own letter
    keys, out = {}, []
    pool = iter(CHARS)
    for i, state in enumerate(palette):
        if short_name(state) in ("air", "cave_air", "void_air"):
            keys[i] = "."
        else:
            keys[i] = next(pool)
        out.append(f"  {keys[i]} = {state}")
    return keys, out


def view_blocks(r):
    x1, y1, z1, x2, y2, z2 = r["box"]
    nx, ny, nz = x2 - x1 + 1, y2 - y1 + 1, z2 - z1 + 1
    idx = r["indices"]
    assert len(idx) == nx * ny * nz, "indices don't match the box size"
    keys, leg = legend(r["palette"])

    def at(x, y, z):  # offsets inside the box
        return keys[idx[(y * nz + z) * nx + x]]

    if nx == 1 or nz == 1:
        along_x = nz == 1
        n, start = (nx, x1) if along_x else (nz, z1)
        axis = "x" if along_x else "z"
        print(f"Cross-section along {axis} {start}..{start + n - 1} at "
              f"{'z ' + str(z1) if along_x else 'x ' + str(x1)}; left = {'west' if along_x else 'north'}")
        for y in range(ny - 1, -1, -1):
            row = "".join(at(i, y, 0) if along_x else at(0, y, i) for i in range(n))
            print(f"y{y1 + y:>4} {row}")
    else:
        for y in range(ny - 1, -1, -1):
            print(f"y {y1 + y} (north up, west left; x {x1}..{x2})")
            for z in range(nz):
                print(f"  z{z1 + z:>6} " + "".join(at(x, y, z) for x in range(nx)))
    print("Legend:")
    print("\n".join(leg))


def view_heightmap(r):
    x1, z1, x2, z2 = r["area"]
    cx, cz = r["columnsX"], r["columnsZ"]
    step = r.get("step", 1)
    pal = [short_name(p) for p in r["palette"]]
    cols = r["columns"]
    if cx == 1 or cz == 1:
        along_x = cz == 1
        print(f"Profile along {'x' if along_x else 'z'}; {'z ' + str(z1) if along_x else 'x ' + str(x1)}")
        prev = None
        for i, (gy, si, wd) in enumerate(cols):
            coord = (x1 if along_x else z1) + i * step
            jump = "" if prev is None else f"{gy - prev:+d}"
            water = f" water {wd}" if wd else ""
            print(f"  {coord:>7}  y{gy:<4} {jump:>4}  {pal[si]}{water}")
            prev = gy
    else:
        low = min(c[0] for c in cols)
        digits = string.digits + string.ascii_lowercase
        print(f"Ground y minus {low} (north up, west left, step {step}); '~' marks water")
        for z in range(cz):
            row = ""
            for x in range(cx):
                gy, _, wd = cols[z * cx + x]
                d = gy - low
                row += "~" if wd else (digits[d] if d < len(digits) else "^")
            print(f"  z{z1 + z * step:>6} {row}")


def main():
    data = json.load(open(sys.argv[1]) if len(sys.argv) > 1 else sys.stdin)
    if "indices" in data:
        view_blocks(data)
    elif "columns" in data:
        view_heightmap(data)
    else:
        sys.exit("Not a read_blocks or get_heightmap result")


if __name__ == "__main__":
    main()
