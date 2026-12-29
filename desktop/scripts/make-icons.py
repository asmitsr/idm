#!/usr/bin/env python3
"""Generate the PLACEHOLDER app icons (desktop + extension).

Design: flat teal rounded square with four account dots (white/orange) —
matches the app tokens (teal #0D9488, orange CTA #EA580C), no text, no
personal branding. Replace with final artwork by dropping in:
  desktop/build/icon.png  (512x512, mac/linux + window icon)
  desktop/build/icon.ico  (multi-size, Windows NSIS/portable)
  extension/icons/icon{16,32,48,128}.png
then delete this script's outputs from version control if unwanted.

Usage: python3 scripts/make-icons.py [--extension]
Needs Pillow (pip install pillow) — build-time only, not an app dependency.
"""
import io
import struct
import sys
from pathlib import Path

from PIL import Image, ImageDraw

TEAL = (13, 148, 136, 255)      # #0D9488
ORANGE = (234, 88, 12, 255)     # #EA580C
WHITE = (255, 255, 255, 255)
DESKTOP = Path(__file__).resolve().parent.parent


def draw(size: int) -> Image.Image:
    s = size * 4  # supersample, then downscale for clean edges
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=s // 5, fill=TEAL)
    r = s * 0.115                      # dot radius
    c = [s * 0.32, s * 0.68]           # dot centres (2x2 grid)
    colours = [WHITE, WHITE, WHITE, ORANGE]
    for (x, y), colour in zip([(c[0], c[0]), (c[1], c[0]),
                               (c[0], c[1]), (c[1], c[1])], colours):
        d.ellipse([x - r, y - r, x + r, y + r], fill=colour)
    return img.resize((size, size), Image.LANCZOS)


def write_ico(path: Path, sizes=(16, 32, 48, 256)) -> None:
    """ICO with PNG-compressed entries (supported since Windows Vista)."""
    pngs = []
    for size in sizes:
        buf = io.BytesIO()
        draw(size).save(buf, "PNG")
        pngs.append((size, buf.getvalue()))
    header = struct.pack("<HHH", 0, 1, len(pngs))
    offset = len(header) + 16 * len(pngs)
    entries, blobs = b"", b""
    for size, png in pngs:
        entries += struct.pack("<BBBBHHII", size % 256, size % 256, 0, 0,
                               1, 32, len(png), offset)
        blobs += png
        offset += len(png)
    path.write_bytes(header + entries + blobs)


def main() -> None:
    build = DESKTOP / "build"
    build.mkdir(exist_ok=True)
    draw(512).save(build / "icon.png")
    write_ico(build / "icon.ico")
    print("wrote", build / "icon.png", "and", build / "icon.ico")
    if "--extension" in sys.argv:
        icons = DESKTOP.parent / "extension" / "icons"
        icons.mkdir(parents=True, exist_ok=True)
        for size in (16, 32, 48, 128):
            draw(size).save(icons / f"icon{size}.png")
        print("wrote extension icons in", icons)


if __name__ == "__main__":
    main()
