#!/usr/bin/env bash
# Regenerates the launcher icon at every density. Needs ImageMagick.
# The icon ships in the repo, so building the APK does not require this.
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
cd "$here"

src="$here/.icon-512.png"
python3 - "$src" <<'PY'
import sys
# Draw the icon with PPM + a hardcoded 5x7 bitmap for the "A", so this works
# even where ImageMagick's font stack is missing glyphs.
w = h = 512
bg = (0x6B, 0x34, 0xDB)
fg = (0xFF, 0xFF, 0xFF)
px = [[bg for _ in range(w)] for _ in range(h)]

# Node-graph hint: three dots joined by a thin line (asset graph).
dots = [(150, 380), (256, 300), (362, 380)]
for (x0, y0) in dots:
    for y in range(h):
        for x in range(w):
            if (x - x0) ** 2 + (y - y0) ** 2 <= 100:
                px[y][x] = fg
for i in range(len(dots) - 1):
    (x0, y0), (x1, y1) = dots[i], dots[i + 1]
    steps = 400
    for s in range(steps + 1):
        t = s / steps
        x = int(x0 + (x1 - x0) * t); y = int(y0 + (y1 - y0) * t)
        for dy in (-7, -6, 6, 7):
            for dx in (-1, 0, 1):
                if 0 <= y + dy < h and 0 <= x + dx < w:
                    px[y + dy][x + dx] = fg

# Bold "A" as a filled triangle with a crossbar cut out.
def in_a(x, y):
    x0, x1 = 176, 336
    top, bottom = 96, 268
    if not (top <= y <= bottom):
        return False
    t = (y - top) / (bottom - top)
    left = x0 + t * 78
    right = x1 - t * 78
    if not (left <= x <= right):
        return False
    # crossbar
    if 200 <= y <= 226 and left + 14 <= x <= right - 14:
        return False
    return True

for y in range(h):
    for x in range(w):
        if in_a(x, y):
            px[y][x] = fg

with open(sys.argv[1], "wb") as f:
    f.write(b"P6\n%d %d\n255\n" % (w, h))
    for row in px:
        f.write(bytes(v for p in row for v in p))
PY

densities=(mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192)
for entry in "${densities[@]}"; do
  name=${entry%%:*}; size=${entry##*:}
  dir="app/res/mipmap-$name"
  mkdir -p "$dir"
  if command -v magick >/dev/null 2>&1; then
    magick "$src" -resize "${size}x${size}" "$dir/ic_launcher.png"
  elif command -v convert >/dev/null 2>&1; then
    convert "$src" -resize "${size}x${size}" "$dir/ic_launcher.png"
  else
    echo "make-icons: ImageMagick not found" >&2; exit 2
  fi
  cp "$dir/ic_launcher.png" "$dir/ic_launcher_round.png"
done

rm -f "$src"
echo "icons written to app/res/mipmap-*"
