"""Draws the DeskDeck logo (clock ring over a grid of tiles, black/yellow/green, same idea as the phone's
launcher icon) and writes DeskDeck.Companion/deskdeck.ico with hand-tuned small sizes.

Run: python3 windows/tools/make_icon.py   (needs Pillow)
"""
import os
import sys
from PIL import Image, ImageDraw

YELLOW = (250, 204, 21, 255)
GREEN = (34, 197, 94, 255)
# Opaque colours only: ImageDraw replaces pixels rather than blending, and a see-through tile would show the
# desktop through the icon (white on a light Explorer theme).
TILE = (66, 66, 66, 255)
SS = 4  # supersampling


def background(d, s, radius):
    # dark rounded square with a soft top-to-bottom gradient and a faint rim
    top, bottom = (30, 30, 30), (8, 8, 8)
    mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, s - 1, s - 1), radius, fill=255)
    grad = Image.new("RGBA", (s, s))
    gd = ImageDraw.Draw(grad)
    for y in range(s):
        t = y / (s - 1)
        gd.line((0, y, s, y), fill=tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3)) + (255,))
    out = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    out.paste(grad, (0, 0), mask)
    ImageDraw.Draw(out).rounded_rectangle((0, 0, s - 1, s - 1), radius, outline=(58, 58, 58, 255), width=max(1, s // 128))
    return out


def full(size):
    """The detailed logo for 32 px and up."""
    s = 256 * SS
    k = SS
    img = background(None, s, 56 * k)
    d = ImageDraw.Draw(img)
    cx, cy, r, w = 128 * k, 76 * k, 44 * k, 13 * k
    d.ellipse((cx - r, cy - r, cx + r, cy + r), outline=YELLOW, width=w)
    hw = 11 * k
    for (x2, y2) in [(128 * k, 50 * k), (148 * k, 90 * k)]:
        d.line((cx, cy, x2, y2), fill=YELLOW, width=hw)
        d.ellipse((x2 - hw / 2, y2 - hw / 2, x2 + hw / 2, y2 + hw / 2), fill=YELLOW)
    d.ellipse((cx - hw / 2, cy - hw / 2, cx + hw / 2, cy + hw / 2), fill=YELLOW)
    tile, gap, x0, y0 = 44 * k, 11 * k, 56 * k, 140 * k
    colors = [[TILE, TILE, YELLOW], [TILE, GREEN, TILE]]
    for row in range(2):
        for col in range(3):
            x, y = x0 + col * (tile + gap), y0 + row * (tile + gap)
            d.rounded_rectangle((x, y, x + tile, y + tile), 9 * k, fill=colors[row][col])
    return img.resize((size, size), Image.LANCZOS)


def small(size):
    """16–24 px: fewer, bigger shapes so it still reads in the tray."""
    s = 256 * SS
    k = SS
    img = background(None, s, 60 * k)
    d = ImageDraw.Draw(img)
    cx, cy, r, w = 128 * k, 84 * k, 54 * k, 26 * k
    d.ellipse((cx - r, cy - r, cx + r, cy + r), outline=YELLOW, width=w)
    if size >= 24:
        d.line((cx, cy + 8 * k, cx, cy - 26 * k), fill=YELLOW, width=22 * k)
    tile, gap, x0, y0 = 62 * k, 14 * k, 25 * k, 168 * k
    for col, c in enumerate([(110, 110, 110, 255), YELLOW, GREEN]):
        x = x0 + col * (tile + gap)
        d.rounded_rectangle((x, y0, x + tile, y0 + 62 * k), 12 * k, fill=c)
    return img.resize((size, size), Image.LANCZOS)


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    out = os.path.join(here, "..", "DeskDeck.Companion", "deskdeck.ico")
    sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
    imgs = [small(n) if n <= 24 else full(n) for n in sizes]
    imgs[-1].save(out, format="ICO", sizes=[(n, n) for n in sizes], append_images=imgs[:-1])
    if len(sys.argv) > 1:  # preview sheet
        sheet = Image.new("RGBA", (sum(sizes) + 10 * len(sizes) + 10, 276), (40, 40, 40, 255))
        x = 10
        for n, im in zip(sizes, imgs):
            sheet.paste(im, (x, 10), im)
            x += n + 10
        sheet.save(sys.argv[1])
    print("wrote", os.path.normpath(out))


if __name__ == "__main__":
    main()
