#!/usr/bin/env python3
"""Makes the launcher's fonts (res/font/pixel.ttf and pixel_bold.ttf) out of glyphs.txt.

    python3 tools/font/make.py          needs fonttools

A letter with marks (á, ậ, Й) is its letter with the marks' own drawings around it; a capital gives up rows for them,
as there are only nine above the line."""
import sys
import unicodedata
from pathlib import Path

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

HERE = Path(__file__).resolve().parent
FONTS = HERE.parents[1] / "Pojarush/src/main/res/font"
PIXEL = 128
ABOVE, BELOW = 9, 2

ABOVE_MARKS = {
    "\u0300": "grave", "\u0301": "acute", "\u0302": "circumflex", "\u0303": "tilde", "\u0304": "macron", "\u0306": "breve",
    "\u0307": "dot", "\u0308": "diaeresis", "\u0309": "hook", "\u030a": "ring", "\u030b": "doubleacute", "\u030c": "caron",
}
BELOW_MARKS = {"\u0323": "below", "\u0326": "comma", "\u0327": "cedilla", "\u0328": "ogonek"}
SAME = dict(zip("АВЕКМНОРСТХІЈЅаеорсухіјѕ\u00a0\u2010\u2011μ", "ABEKMHOPCTXIJSaeopcyxijs --µ"))
# Their marks go over the letter, and not over the horn beside it.
HORNED = {"ơ": 5, "ư": 5, "Ơ": 7, "Ư": 7}


class Glyph:
    """Pixels by column and row; row 0 stands on the line."""

    def __init__(self, pixels, width):
        self.pixels, self.width = frozenset(pixels), width

    @classmethod
    def of(cls, rows, drop=0):
        top = len(rows) - 1 - drop
        return cls({(x, top - y) for y, row in enumerate(rows) for x, c in enumerate(row) if c == "#"}, len(rows[0]))


def read(path):
    drawn = {}
    for block in path.read_text(encoding="utf-8").split("\n\n"):
        lines = block.strip("\n").split("\n")
        if lines[0].startswith("# "):
            continue
        name, _, drop = lines[0].partition(" ")
        rows = lines[1:]
        if not rows or len({len(r) for r in rows}) != 1 or set("".join(rows)) - set("#."):
            sys.exit(f"{lines[0]!r} is not drawn well")
        name = {"hash": "#"}.get(name, name)
        if name in drawn:
            sys.exit(f"{name!r} is drawn twice")
        drawn[name] = (rows, int(drop or 0))
    return drawn


def squeeze(rows, most):
    """Takes rows out of the middle of a letter, where two are the same."""
    rows = list(rows)
    while len(rows) > most:
        twice = [i for i in range(len(rows) - 1) if rows[i] == rows[i + 1]]
        rows.pop(min(twice, key=lambda i: abs(i - len(rows) / 2)) if twice else 1)
    return rows


def compose(drawn, letter, marks):
    over = [ABOVE_MARKS[m] for m in marks if m in ABOVE_MARKS]
    under = [BELOW_MARKS[m] for m in marks if m in BELOW_MARKS]
    if over:
        letter = {"i": "ı", "j": "ȷ"}.get(letter, letter)
    rows, drop = drawn[letter]
    heads = [drawn[m][0] for m in over]
    side = over[1:] and over[0] == "circumflex" and over[1] in ("acute", "grave", "hook")
    nested = over[1:] and over[0] == "breve" and over[1] in ("acute", "grave", "hook")
    gap = 0 if over == ["ring"] else 1
    tall = 3 if side or nested else sum(len(h) for h in heads)
    if over:
        rows = squeeze(rows, max(5, ABOVE - gap - tall) + drop)
    base = Glyph.of(rows, drop)
    room = 5 if letter in HORNED else base.width
    top = min(len(rows) - drop, HORNED.get(letter, 99))
    pixels, at = set(base.pixels), 0
    line = top + gap
    for i, head in enumerate(heads):
        wide = len(head[0])
        x = (room - wide) // 2
        if i and side:
            x, line = at + len(heads[0][0]) + 1, line - 1
        elif i and nested:
            line -= 1
        else:
            at = x
        pixels |= {(x + c, line + len(head) - 1 - r) for r, row in enumerate(head) for c, p in enumerate(row) if p == "#"}
        line += len(head)
    for mark in under:
        foot = drawn[mark][0]
        wide = len(foot[0])
        x = room - wide if mark == "ogonek" else (room - wide) // 2
        if drop:
            x, foot = base.width + 1, foot[-1:]
        pixels |= {(x + c, -1 - r) for r, row in enumerate(foot) for c, p in enumerate(row) if p == "#"}
    left = min(0, min(x for x, _ in pixels))
    pixels = {(x - left, y) for x, y in pixels}
    return Glyph(pixels, max(base.width - left, max(x for x, _ in pixels) + 1))


def outlines(pixels):
    """The edges of the drawing: filled on the right of each, so that neighbours are one shape without seams."""
    edges = {}
    for x, y in pixels:
        for there, start, end in (
            ((x, y + 1), (x, y + 1), (x + 1, y + 1)), ((x + 1, y), (x + 1, y + 1), (x + 1, y)),
            ((x, y - 1), (x + 1, y), (x, y)), ((x - 1, y), (x, y), (x, y + 1)),
        ):
            if there not in pixels:
                edges.setdefault(start, []).append(end)
    shapes = []
    while edges:
        start = min(edges)
        here, way, shape = start, None, []
        while True:
            ends = edges[here]
            # Where two pixels only touch at a corner, each keeps its own shape.
            pick = min(ends, key=lambda e: 0 if way is None or (e[0] - here[0], e[1] - here[1]) == (way[1], -way[0]) else 1)
            ends.remove(pick)
            if not ends:
                del edges[here]
            step = (pick[0] - here[0], pick[1] - here[1])
            if step != way:
                shape.append(here)
            here, way = pick, step
            if here == start:
                break
        if len(shape) > 1 and (shape[1][0] - shape[0][0] == 0) == (shape[0][0] - shape[-1][0] == 0):
            shape.pop(0)
        shapes.append(shape)
    return shapes


def draw(glyph, bold):
    pen = TTGlyphPen(None)
    scale = 2 if bold else 1
    # Bold is half a pixel more to the right, on a grid twice as fine.
    pixels = glyph.pixels if not bold else {
        (x * 2 + dx, y * 2 + dy) for x, y in glyph.pixels for dx in (0, 1, 2) for dy in (0, 1)
    }
    for shape in outlines(set(pixels)):
        points = [(x * PIXEL // scale, y * PIXEL // scale) for x, y in shape]
        pen.moveTo(points[0])
        for point in points[1:]:
            pen.lineTo(point)
        pen.closePath()
    return pen.glyph()


def build(glyphs, bold, path):
    more = PIXEL // 2 if bold else 0
    names = {c: f"uni{ord(c):04X}" for c in glyphs}
    box = Glyph.of(["#####", "#...#", "#...#", "#...#", "#...#", "#...#", "#####"])
    shapes = {".notdef": draw(box, bold), **{names[c]: draw(g, bold) for c, g in glyphs.items()}}
    widths = {".notdef": 6 * PIXEL + more, **{names[c]: (g.width + 1) * PIXEL + (more if g.pixels else 0) for c, g in glyphs.items()}}
    font = FontBuilder(8 * PIXEL, isTTF=True)
    font.setupGlyphOrder(list(shapes))
    font.setupCharacterMap({ord(c): n for c, n in names.items()})
    font.setupGlyf(shapes)
    font.setupHorizontalMetrics({n: (w, shapes[n].xMin if shapes[n].numberOfContours else 0) for n, w in widths.items()})
    font.setupHorizontalHeader(ascent=ABOVE * PIXEL, descent=-BELOW * PIXEL)
    style = "Bold" if bold else "Regular"
    font.setupNameTable({
        "copyright": "Copyright (c) 2026 WandersTest3. Part of Pojarush, whose LICENSE applies to it.",
        "familyName": "Pojarush Pixel", "styleName": style, "uniqueFontIdentifier": f"Pojarush Pixel {style}",
        "fullName": f"Pojarush Pixel {style}", "psName": f"PojarushPixel-{style}", "version": "Version 1.000",
        "designer": "Wanders_Test3", "vendorURL": "https://github.com/WandersTest3/Pojarush_Test3",
    })
    font.setupOS2(
        sTypoAscender=ABOVE * PIXEL, sTypoDescender=-BELOW * PIXEL, sTypoLineGap=0, usWinAscent=11 * PIXEL, usWinDescent=BELOW * PIXEL,
        sxHeight=5 * PIXEL, sCapHeight=7 * PIXEL, usWeightClass=700 if bold else 400, fsSelection=0x20 if bold else 0x40,
    )
    font.setupPost(underlinePosition=-PIXEL, underlineThickness=PIXEL)
    font.font["head"].macStyle = 1 if bold else 0
    # The same file from the same drawings.
    font.font["head"].created = font.font["head"].modified = 3_849_724_800
    font.font.recalcTimestamp = False
    path.parent.mkdir(parents=True, exist_ok=True)
    font.save(path)


def main():
    drawn = read(HERE / "glyphs.txt")
    glyphs = {" ": Glyph((), 2)}
    glyphs.update({c: Glyph.of(rows, drop) for c, (rows, drop) in drawn.items() if len(c) == 1})
    for code in [*range(0xC0, 0x250), *range(0x400, 0x460), *range(0x1E00, 0x1EFA)]:
        c = chr(code)
        if c in glyphs or c in SAME:
            continue
        letter, *marks = unicodedata.normalize("NFD", c)
        if "\u031b" in marks:
            marks.remove("\u031b")
            letter = unicodedata.normalize("NFC", letter + "\u031b")
        letter = SAME.get(letter, letter)
        if letter in drawn and marks and all(m in ABOVE_MARKS or m in BELOW_MARKS for m in marks):
            glyphs[c] = compose(drawn, letter, marks)
    for c, like in SAME.items():
        glyphs[c] = glyphs[like]
    glyphs = dict(sorted(glyphs.items()))
    build(glyphs, False, FONTS / "pixel.ttf")
    build(glyphs, True, FONTS / "pixel_bold.ttf")
    print(f"{len(glyphs)} characters")
    return glyphs


if __name__ == "__main__":
    main()
