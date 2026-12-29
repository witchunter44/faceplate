# SPDX-License-Identifier: CC0-1.0
"""Jelly: see-through turquoise plastic with a circuit board inside, and five sweets for buttons. 1999."""
import sys
import numpy as np
from PIL import Image
import pixels
from pixels import *
from relief import *

INK, SEA, ORANGE = "#07393C", "#17A7A3", "#FF7A12"
LCD, LCD_OFF, LCD_INK = "#B4C2A0", "#9FAE8B", "#1C2A1A"
SWEETS = {"previous": "#2E63E8", "play": "#35B512", "pause": "#FF8208", "stop": "#EE2440", "next": "#8C36D2"}
KEYS = 40
H = arrange(
    player={"height": 178},
    elements={
        **{n: {"x": 6 + 41 * i, "y": 130, "w": KEYS, "h": KEYS} for i, n in enumerate(SWEETS)},
        "curve": {"pad": 4}, "total": {"x": 195, "w": 58, "pad": 4},
        "shuffle": {"x": 213, "y": 132, "w": 50, "h": 17}, "repeat": {"x": 213, "y": 151, "w": 50, "h": 17},
    },
)


def board(w, h, seed):
    """What can be made out behind the plastic: traces, chips, coils and a ribbon cable. 0..1, a little out of focus."""
    r = np.random.default_rng(seed)
    a = np.full((h, w), .5)
    for _ in range(w * h // 700):  # traces run straight and turn by 45 degrees
        x, y = int(r.integers(0, w)), int(r.integers(0, h))
        dx, dy = [(1, 0), (0, 1), (1, 1), (1, -1), (-1, 0)][r.integers(0, 5)]
        for leg in range(3):
            for _ in range(int(r.integers(8, 34))):
                x, y = x + dx, y + dy
                if 0 <= x < w and 0 <= y < h:
                    a[y, x] = .78
            dx, dy = (dx, 0) if dy else (dx, int(r.choice([-1, 1])))
        for k in range(-1, 2):
            for j in range(-1, 2):
                if 0 <= x + k < w and 0 <= y + j < h:
                    a[y + j, x + k] = .95 if (k or j) else .2
    for _ in range(w * h // 5200):  # chips with their legs
        cw, ch = int(r.integers(14, 40)), int(r.integers(9, 20))
        x, y = int(r.integers(0, max(1, w - cw))), int(r.integers(0, max(1, h - ch)))
        a[y:y + ch, x:x + cw] = .1
        for k in range(x + 1, min(w, x + cw) - 1, 3):
            for yy in (y - 1, y - 2, y + ch, y + ch + 1):
                if 0 <= yy < h:
                    a[yy, k] = .9
        a[y + 2:y + 3, x + 2:x + cw - 4] = .3
    for _ in range(w * h // 9000):  # round capacitors
        q = int(r.integers(4, 8))
        x, y = int(r.integers(q, w - q)), int(r.integers(q, max(q + 1, h - q)))
        yy, xx = np.mgrid[0:h, 0:w]
        far = np.hypot(xx - x, yy - y)
        a[far < q] = .22
        a[far < q - 2] = .85
        a[(far < q - 2) & (np.abs(xx - x) < 1)] = .4
    for _ in range(2):  # out of focus, because the board lies deeper than the shell
        a = (a + np.roll(a, 1, 0) + np.roll(a, 1, 1) + np.roll(a, -1, 0) + np.roll(a, -1, 1)) / 5
    return a


def shell(s, y, h, seed, top=9, bottom=9, screws=(), clear=True, dim=1.0):
    """The plastic case of one module."""
    d = np.minimum(*[rounded(W, h * 2, r)[:h * SS] if k == 0 else rounded(W, h * 2, r)[h * SS:] for k, r in ((0, top), (1, bottom))])
    x = np.arange(W)
    side = 1 - np.abs(x - 118) / 210
    base = rgb(SEA)[None, None] * (side[None, :, None] * .45 + .55)
    base = np.repeat(base, h, 0)
    inside = board(W, h, seed) if clear else np.full((h, W), .5)
    base *= (.44 + .98 * inside)[..., None]
    base += (inside[..., None] - .5) * np.array([-40, 26, -20])
    base[::4] += 7  # the fine ribs that kept plastic from looking greasy
    base[1::4] -= 5
    edge = small(np.repeat(np.clip(d, 0, 9)[..., None], 3, 2), d)[0][..., 0]
    rim = np.clip(edge / 7, 0, 1)
    base *= (.55 + .45 * rim)[..., None]
    glow = np.clip((np.arange(h) / h - .55) / .45, 0, 1)[:, None] * rim
    base += glow[..., None] * np.array([14, 40, 38])
    base = base * dim
    pic, cover = small(np.repeat(np.repeat(base, SS, 0), SS, 1), d)
    s.put(0, y, (pic, cover))
    # a dark outline and, inside it, the light that runs along the upper edge
    ring = lambda a, b: small(np.zeros((*d.shape, 3)), np.minimum(d - a, b - d))[1]
    s.mask(0, y, ring(0, 1.1), "#053033")
    lightline = ring(1.1, 2.1) * np.clip(1.1 - np.arange(h)[:, None] / max(24, h * .5), .12, 1)
    s.mask(0, y, lightline * .85, "#D8FFFB")
    s.mask(0, y, ring(1.1, 2.1) * (np.arange(h)[:, None] > h - 8) * .5, "#7DF0E6")
    for sx, sy in screws:
        screw(s, sx, y + sy)


def screw(s, x, y):
    d = disc(8, 8)
    s.mask(x, y, small(np.zeros((*d.shape, 3)), d)[1], "#04383A")
    d = disc(8, 8, 1)
    n = lit(dome(d, 2.4), "#B9C4C6", gloss=.6)
    s.put(x, y, small(n, d))
    for k in range(2, 6):
        s.fill(x + k, y + 3, 1, 2, "#3A4C50")
        s.fill(x + 3, y + k, 2, 1, "#3A4C50")


def mirror(s, y, h, strength=.30):
    """A window mirrored in the top of the shell; its lower edge is sharp and slightly bent."""
    x = np.arange(W)
    low = h * (.62 + .38 * ((x - W / 2) / (W / 2)) ** 2)
    m = (np.arange(h)[:, None] < low[None]) * (np.linspace(1, .35, h)[:, None]) * strength
    m[:, :6] = m[:, W - 6:] = 0
    s.mask(0, y, m, "#FFFFFF")


def title(s, y, name, lit_up):
    m = letters(name, "ostry-gro-11", 11, 1)
    x = (W - m.shape[1]) // 2
    s.mask(x + 1, y + 6, m, "#064347")
    s.mask(x, y + 5, m, "#FFFFFF" if lit_up else "#E4FFFC")
    for a, b in ((36, x - 8), (x + m.shape[1] + 7, W - 36)):
        for k in range(a, b - 2, 6):  # ventilation holes
            s.fill(k, y + 8, 3, 3, "#064347")
            s.hline(k, y + 11, 3, "#7FE6DE")


def ice(s, r, down=False, radius=8, tint="#E9FBF8"):
    """Milky white plastic."""
    x, y, w, h = r
    d = rounded(w, h, radius)
    s.mask(x, y, small(np.zeros((*d.shape, 3)), d)[1], INK)
    d = rounded(w, h, radius, 1)
    stops = [(0, "#FFFFFF"), (h * .16, "#F6FFFD"), (h * .46, tint), (h * .5, "#CFEBE8"), (h * .82, "#DDF6F3"), (h - 1, "#8FC9C6")] if not down else [(0, "#6FA9A7"), (h * .2, "#A6D2CF"), (h * .55, "#BCE2DF"), (h - 1, "#D8F5F2")]
    rows = np.repeat(np.repeat(ramp(stops, h)[:, None], w * SS, 1), SS, 0)
    s.put(x, y, small(rows, d))
    if not down:
        s.mask(x, y, small(np.zeros((*d.shape, 3)), np.minimum(d, 1 - d))[1] * np.linspace(.9, 0, h)[:, None], "#FFFFFF")
    return 1 if down else 0


@thing
def sweet(s, name, down):
    x, y, w, h = rect(name)
    c = SWEETS[name]
    d = disc(w, h)
    s.mask(x + 1, y + 2, small(np.zeros((*d.shape, 3)), d)[1] * .35, "#022A2C")  # the shadow it throws into its hole
    s.mask(x, y, small(np.zeros((*d.shape, 3)), d)[1], "#063F42")
    d = disc(w, h, 1.2)
    s.put(x, y, small(gel(d, rgb(c) * (.62 if down else 1), 9, glow=.35 if down else .75, cap=.35 if down else .8), d))
    k = 1 if down else 0
    rows = ICONS[name].strip("\n").split("\n")
    s.icon(x + (w - len(rows[0])) // 2 + k, y + (h - len(rows)) // 2 + 1 + k, ICONS[name].replace(".", " "), "#FFFFFF", shade=rgb(c) * .35)


def lamp(s, x, y, on):
    d = disc(7, 7)
    s.mask(x, y, small(np.zeros((*d.shape, 3)), d)[1], "#4F7F80")
    d = disc(7, 7, .8)
    s.put(x, y, small(gel(d, ORANGE if on else "#7C4A2C", 2.2, glow=1.2 if on else .1, cap=.7), d))


@thing
def text_button(s, name, label, down, led=None):
    x, y, w, h = r = rect(name)
    k = ice(s, r, down and led is None, min(9, h // 2))
    if led is None:
        s.text(x + w // 2 + k, y + (h - 5) // 2 + k, label, "#0B4F55", anchor="m", shade=None if down else "#FFFFFF")
        return
    lamp(s, x + 4, y + (h - 7) // 2, led)
    s.text(x + 12 + (w - 16) // 2, y + (h - 5) // 2, label, "#0B4F55", anchor="m", shade="#FFFFFF")


def glass(s, x, y, w, h, radius=6, paper=False):
    """The window of the display, set into a milky frame."""
    d = rounded(w + 8, h + 8, radius + 3)
    s.mask(x - 4, y - 4, small(np.zeros((*d.shape, 3)), d)[1], INK)
    d = rounded(w + 8, h + 8, radius + 3, 1)
    s.put(x - 4, y - 4, small(lit(dome(d, 3), "#E4F6F3", ambient=.5, diffuse=.62, gloss=.4, sky=.1), d))
    d = rounded(w + 2, h + 2, radius)
    s.mask(x - 1, y - 1, small(np.zeros((*d.shape, 3)), d)[1], "#2E4A40")
    d = rounded(w, h, radius - 1)
    m = small(np.zeros((*d.shape, 3)), d)[1]
    s.vgrad(x, y, w, h, [(0, "#8A9878"), (2, "#A5B391"), (6, LCD), (h * .6, LCD), (h - 1, "#C6D3B4")] if not paper else ["#CFE6E2", "#EAF7F4", "#F2FCFA"], m)
    if not paper:  # the pixels of a passive display are visible as a grid
        s.a[y + 1:y + h - 1:2, x + 2:x + w - 2] -= 3


@thing
def groove(s, r, filled, vertical=False, center=False):
    """A glass tube with orange juice in it."""
    x, y, w, h = r
    if vertical:
        cx = x + w // 2
        for k in range(0, h - 10, 8):
            s.hline(cx - 9, y + 5 + k, 3, "#BFF5EF")
            s.hline(cx + 6, y + 5 + k, 3, "#BFF5EF")
        tx, ty, tw, th = cx - 4, y, 8, h
    else:
        tx, ty, tw, th = x, y + h // 2 - 4, w, 9
    d = rounded(tw, th, 5)
    m = lambda e: small(np.zeros((*e.shape, 3)), e)[1]
    s.mask(tx, ty, m(d), "#053F42")
    d = rounded(tw, th, 5, 1)
    long = th if vertical else tw
    across = ["#6B2600", "#FF6A00", "#FF9A2E", "#FFC36A", "#E85F00"] if filled else ["#0A6A6C", "#128A89", "#2FB5B0", "#6FDCD5", "#1B8E8C"]
    (s.hgrad if vertical else s.vgrad)(tx, ty, tw, th, across, m(d))
    if vertical:
        s.vline(tx + 2, ty + 4, th - 8, "#FFE3B8" if filled else "#B9F2EC")
    else:
        s.hline(tx + 4, ty + 2, tw - 8, "#FFE3B8" if filled else "#B9F2EC")
    if filled:
        r_ = np.random.default_rng(long)
        for _ in range(long // 9):  # bubbles
            a, b = int(r_.integers(4, long - 4)), int(r_.integers(3, 6))
            (s.fill(tx + b, ty + a, 1, 1, "#FFE9C8") if vertical else s.fill(tx + a, ty + b, 1, 1, "#FFE9C8"))


def panel(down, bare=False):
    s = Sheet()
    s.bare = bare
    s.alpha = np.zeros((s.h, s.w))
    # ------------------------------------------------------------- player
    shell(s, 0, LAYOUT["player"]["height"], 3)
    mirror(s, 2, 15)
    title(s, 0, "faceplate", down)
    with part(s):
        for n, art, dy in (("menu", "menu", 4), ("skins", "eject", 3)):
            x, y, w, h = r = rect(n)
            k = ice(s, r, down, 6)
            s.icon(x + 8 + k, y + dy + k, ICONS[art].replace(".", " "), "#0B4F55" if n == "menu" else "#C24A00")
    glass(s, 10, 24, 250, 58)
    with part(s):
        cx, cy, _, _ = rect("clock")
        ghost = digit("8")
        for gx in (8, 22, 41, 55):
            s.mask(cx + gx + 1, cy, ghost, LCD_OFF)
        s.mask(cx + 36, cy, digit(":"), LCD_OFF)
    s.vline(103, 28, 50, "#94A380")
    s.hline(106, 64, 114, "#94A380")
    with part(s):
        x, y, w, h = rect("cover")
        s.frame(x - 1, y - 1, w + 2, h + 2, "#7E8D6C")
    groove(s, rect("volume"), down)
    groove(s, rect("balance"), down, center=True)
    text_button(s, "eqToggle", "EQ", down, led=down)
    text_button(s, "listToggle", "PL", down, led=down)
    groove(s, rect("seek"), down)
    for name in SWEETS:
        sweet(s, name, down)
    text_button(s, "shuffle", "SHUFF", down, led=down)
    text_button(s, "repeat", "REP", down, led=down)
    # ------------------------------------------------------------- equalizer
    oy = ORIGIN["eq"]
    shell(s, oy, LAYOUT["eq"]["height"], 8)
    mirror(s, oy + 2, 15)
    for x in (10, W - 18):
        screw(s, x, oy + 5)
    title(s, oy, "equalizer", down)
    text_button(s, "eqOn", "ON", down, led=down)
    text_button(s, "presets", "PRESETS", down)
    with part(s):
        x, y, w, h = rect("curve")
        glass(s, x + 4, y + 4, w - 8, h - 8, 3)
    names = ["preamp"] + [f"band{i}" for i in range(10)]
    for name in names:
        groove(s, rect(name), down, vertical=True)
    for label, name in zip(["PRE", "60", "170", "310", "600", "1K", "3K", "6K", "12K", "14K", "16K"], names):
        x, y, w, h = rect(name)
        s.text(x + w // 2, y + h + 3, label, "#FFFFFF", anchor="m", shade="#064347")
    # ------------------------------------------------------------- playlist
    oy, body, foot = ORIGIN["listTitle"], LAYOUT["list"]["body"], LAYOUT["list"]["footer"]
    whole = LAYOUT["list"]["title"] + body + foot
    shell(s, oy, whole, 21, screws=((256, whole - 14),))
    mirror(s, oy + 2, 15)
    for x in (10, W - 18):
        screw(s, x, oy + 5)
    title(s, oy, "playlist", down)
    y = ORIGIN["listBody"]
    row = s.a[y + body // 2 - 4:y + body // 2 + 4].mean(0)
    s.a[y:y + body] = row  # this part grows with the screen, so every row is the same
    s.alpha[y:y + body] = s.alpha[y + body // 2]
    s.a[y:y + body, 0] = rgb("#053033"); s.a[y:y + body, W - 1] = rgb("#053033")
    for x, c in ((4, INK), (5, "#F4FFFD"), (6, "#D5EDEA"), (7, "#5E8F8C"), (262, "#5E8F8C"), (263, "#F4FFFD"), (264, "#B4D8D5"), (265, INK)):
        s.vline(x, y, body, c)
    s.fill(8, y, 254, body, flat("#EFFBF7"))
    s.fill(4, y, 262, 1, INK); s.fill(5, y + 1, 260, 1, "#F4FFFD"); s.fill(7, y + 2, 256, 1, "#5E8F8C")
    f = ORIGIN["listFooter"]
    s.fill(7, f, 256, 1, "#A9CDCA"); s.fill(5, f + 1, 260, 1, "#D5EDEA"); s.fill(4, f + 2, 262, 1, INK)
    for name, label in (("library", "LIBRARY"), ("add", "ADD"), ("remove", "REMOVE"), ("save", "LISTS")):
        text_button(s, name, label, down)
    with part(s):
        x, y, w, h = rect("total")
        glass(s, x + 4, y + 4, w - 8, h - 8, 4)
    return s


SEGMENTS = {"0": "abcdef", "1": "bc", "2": "abged", "3": "abgcd", "4": "fgbc", "5": "afgcd", "6": "afgedc", "7": "abc", "8": "abcdefg", "9": "abcdfg", "-": "g", " ": ""}


def digit(ch):
    """Upright liquid crystal segments with gaps between them, 13 x 23."""
    if ch == ":":
        m = np.zeros((23, 5), bool)
        m[7:10, 1:4] = m[14:17, 1:4] = True
        return m
    m = np.zeros((23, 12), bool)
    on = SEGMENTS[ch]
    for k, (name, y) in enumerate((("a", 0), ("g", 10), ("d", 20))):
        if name in on:
            for j in range(3):
                i = {"a": j, "g": abs(j - 1), "d": 2 - j}[name]
                m[y + j, 1 + i:11 - i] = True
    for name, x, y0, y1 in (("f", 0, 1, 11), ("b", 9, 1, 11), ("e", 0, 12, 22), ("c", 9, 12, 22)):
        if name in on:
            for j in range(3):
                i = j if x == 0 else 2 - j
                m[y0 + i:y1 - i, x + j] = True
    return m


def glyph_strip(chars, width):
    im = np.zeros((23, sum(width(c) for c in chars), 4), np.uint8)
    x = 0
    for c in chars:
        g = digit(c)
        im[:, x:x + g.shape[1]][g] = [*rgb(LCD_INK).astype(int), 255]
        x += width(c)
    return Image.fromarray(im, "RGBA")


def bead(s, x, y, w, h, c=ORANGE):
    d = rounded(w, h, 9)
    s.mask(x, y, small(np.zeros((*d.shape, 3)), d)[1], "#4A1C00")
    d = rounded(w, h, 9, 1)
    s.put(x, y, small(gel(d, c, 5, glow=.8, cap=.85), d))


def window():
    s = Sheet(W, 64, "#148A88")
    s.alpha = np.zeros((64, W))
    plain = Sheet(W, 80, "#000000")
    plain.alpha = np.zeros((80, W))
    shell(plain, 0, 80, 13, 1, 1, clear=False, dim=.66)
    s.alpha[:34] = 1
    s.a[:18] = plain.a[:18]
    s.a[18:34] = plain.a[30:46]
    s.a[17] = rgb("#053033"); s.a[16] = rgb("#0A6A6C")
    mirror(s, 2, 13, .16)
    s.a[0] = rgb("#053033")
    ice(s, (0, 36, 48, 24), False, 9)
    ice(s, (50, 36, 48, 24), True, 9)
    s.fill(100, 36, 48, 24, INK)
    s.fill(101, 37, 46, 22, "#A9CDCA")
    s.fill(102, 38, 45, 21, flat("#EFFBF7"))
    for x, on in ((150, False), (164, True)):
        d = disc(12, 12)
        s.mask(x, 36, small(np.zeros((*d.shape, 3)), d)[1], "#053F42")
        d = disc(12, 12, 1)
        s.put(x, 36, small(gel(d, ORANGE if on else "#0E6F70", 3, glow=1.1 if on else .3), d))
    bead(s, 178, 36, 10, 24)
    for x, full in ((190, False), (230, True)):
        groove(s, (x, 36, 38, 9), full)
    return s


def strip():
    s = Sheet(W, STRIP, "#148A88")
    s.alpha = np.zeros((STRIP, W))
    colors = {"text": "#0B4F55", "dim": "#5B8B8A", "playing": "#C43E00", "selection": "#9FE0D8", "display": LCD_INK, "accent": ORANGE, "low": LCD_INK, "mid": LCD_INK, "high": LCD_INK}
    w = LAYOUT["well"]
    for k, c in colors.items():
        s.fill(LAYOUT["wells"][k]["x"], w["y"], w["w"], w["h"], c)
    for name, k in LAYOUT["knobs"].items():
        bead(s, k["x"], k["y"], k["w"], k["h"])
    return s


if __name__ == "__main__":
    chars = "0123456789-: "
    width = lambda c: 5 if c == ":" else 14
    art = [panel(False).image(), panel(True).image(), strip().image(), window().image(), panel(False, True).image()]
    if len(sys.argv) > 1:
        sheet(sys.argv[1], *art[:4])
    save("jelly", *art[:3], {
        "format": 1, "name": "Jelly", "author": "Faceplate", "license": "CC0-1.0",
        "fonts": {
            "display": {"file": "ostry-sans-11.ttf", "size": 11}, "small": {"file": "silkscreen.ttf", "size": 8}, "list": {"file": "ostry-sans-11.ttf", "size": 11},
            "clock": {"glyphs": "clock.png", "chars": chars, "widths": [width(c) for c in chars]},
        },
        "colors": {"peak": LCD_INK}, "spectrum": [LCD_INK] * 2, "shapes": True,
    }, {"clock.png": glyph_strip(chars, width), "window.png": art[3], "bare.png": art[4], "map.png": shapes({n: np.array(Image.fromarray((disc(KEYS, KEYS) > 0).astype(np.uint8)).resize((KEYS, KEYS), 0)) > 0 for n in SWEETS})})
