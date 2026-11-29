"""Glyph ranges for map labels (MapLibre glyphs PBF) from the bundled UI font. Needs Pillow, numpy and fontTools.

    python scripts/make_glyphs.py

Offline maps cannot fetch glyphs, so the few ranges labels use are assets of feature:map.
"""
import pathlib

import numpy as np
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw, ImageFont

ROOT = pathlib.Path(__file__).resolve().parent.parent
FONT = ROOT / "core/designsystem/src/main/res/font/atkinson_next.ttf"
OUT = ROOT / "feature/map/src/main/assets/glyphs/map"
SIZE, BUFFER, RADIUS, CUTOFF, SCALE = 24, 3, 8, 0.25, 8
WEIGHT = 600  # readable over imagery


def varint(n):
    out = bytearray()
    while True:
        out.append(n & 0x7F | (0x80 if n > 0x7F else 0))
        n >>= 7
        if not n:
            return bytes(out)


def uint(field, n):
    return varint(field << 3) + varint(n)


def sint(field, n):
    return uint(field, n * 2 if n >= 0 else -n * 2 - 1)


def data(field, b):
    return varint(field << 3 | 2) + varint(len(b)) + b


def sdf(mask, w, h):
    """Signed distance (pixels, + outside) at the centres of the buffered w x h grid, from a SCALE times larger mask."""
    inside = np.pad(mask, BUFFER * SCALE) > 127
    edge = np.zeros_like(inside)
    edge[:, 1:] |= inside[:, 1:] != inside[:, :-1]
    edge[1:, :] |= inside[1:, :] != inside[:-1, :]
    ey, ex = np.nonzero(edge)
    gy, gx = np.mgrid[0 : h + 2 * BUFFER, 0 : w + 2 * BUFFER]
    cy, cx = (gy + 0.5) * SCALE, (gx + 0.5) * SCALE
    d = np.full(cy.shape, 1e9)
    for part in np.array_split(np.arange(len(ey)), max(1, len(ey) // 500)):
        d = np.minimum(d, np.min(np.hypot(cy[..., None] - ey[part], cx[..., None] - ex[part]), axis=-1))
    d /= SCALE
    d[inside[cy.astype(int), cx.astype(int)]] *= -1
    return np.clip(np.round(255 - 255 * (d / RADIUS + CUTOFF)), 0, 255).astype(np.uint8)


def main():
    big = ImageFont.truetype(str(FONT), SIZE * SCALE)
    big.set_variation_by_axes([WEIGHT])
    cmap = TTFont(FONT).getBestCmap()
    cap = -big.getbbox("H", anchor="ls")[1] / SCALE
    OUT.mkdir(parents=True, exist_ok=True)
    for start in (0, 256, 8192):
        glyphs = b""
        for code in range(start, start + 256):
            if code not in cmap or code < 32:
                continue
            ch = chr(code)
            advance = round(big.getlength(ch) / SCALE)
            l, t, r, b = big.getbbox(ch, anchor="ls")
            g = uint(1, code)
            if r > l and b > t:
                # Snap the box outwards to whole target pixels.
                l, t, r, b = l // SCALE, t // SCALE, -(-r // SCALE), -(-b // SCALE)
                w, h = r - l, b - t
                im = Image.new("L", (w * SCALE, h * SCALE))
                ImageDraw.Draw(im).text((-l * SCALE, -t * SCALE), ch, font=big, fill=255, anchor="ls")
                g += data(2, sdf(np.asarray(im), w, h).tobytes()) + uint(3, w) + uint(4, h) + sint(5, l)
                # MapLibre centres text whose capitals reach from -8 px down (its offset is 17 px for a 24 px font).
                g += sint(6, round(-t - cap) - 8)
            else:
                g += uint(3, 0) + uint(4, 0) + sint(5, 0) + sint(6, 0)
            glyphs += data(3, g + uint(7, advance))
        stack = data(1, b"map") + data(2, f"{start}-{start + 255}".encode()) + glyphs
        (OUT / f"{start}-{start + 255}.pbf").write_bytes(data(1, stack))
        print(start, len(stack))


main()
