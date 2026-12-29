# SPDX-License-Identifier: CC0-1.0
"""Bathyscaphe: the inside of a small yellow submarine. A track is a dive: turning the depth gauge moves through it."""
import sys
import numpy as np
from PIL import Image
from pixels import *
from relief import *

INK, HULL, BRASS1, BRASS2, BRASS3 = "#140D05", "#E0A416", "#FFF0B0", "#C9A04A", "#6E4A14"
GLOW, GLOW_OFF, SEA = "#8CFFC8", "#123A34", "#04202E"
KEYS = ("previous", "play", "pause", "stop", "next")
FRAMES, DIAL = 61, 92
H = arrange(
    player={"height": 182},
    elements={
        "seek": {"x": 6, "y": 21, "w": DIAL, "h": DIAL, "round": True},
        "clock": {"x": 26, "y": 89, "w": 52, "h": 13}, "state": {"x": 250, "y": 81, "w": 9, "h": 9},
        "cover": {"x": 217, "y": 21, "w": 48, "h": 48, "round": True, "pad": 5},
        "song": {"x": 107, "y": 25, "w": 104}, "info": {"x": 107, "y": 39, "w": 104}, "info2": {"x": 107, "y": 49, "w": 104}, "subtitle": {"x": 107, "y": 79, "w": 138},
        "visual": {"x": 107, "y": 92, "w": 151, "h": 17},
        "volume": {"y": 118, "x": 8, "w": 112}, "balance": {"y": 118, "x": 126, "w": 62}, "eqToggle": {"y": 118}, "listToggle": {"y": 118},
        **{n: {"x": 6 + 41 * i, "y": 138, "w": 40, "h": 40} for i, n in enumerate(KEYS)},
        "shuffle": {"x": 213, "y": 141, "w": 50}, "repeat": {"x": 213, "y": 160, "w": 50},
        "curve": {"pad": 3}, "total": {"pad": 3},
    },
    knobs={"volume": {"x": 208, "y": 3, "w": 16, "h": 18}, "eq": {"x": 234, "y": 5, "w": 18, "h": 12}},
)
blank = lambda d: np.zeros((*d.shape, 3))
cover = lambda d: small(blank(d), d)[1]


def paint(h, seed):
    """Yellow oil paint on steel: brush marks, runs of rust, scratches down to the primer."""
    y, x = np.mgrid[0:h, 0:W]
    c = np.zeros((h, W, 3)) + rgb(HULL)
    c *= (.90 + .16 * np.sin((x / W) * np.pi))[..., None]
    c += ((noise(h, W, seed, .5, 3, .9) - .5) * 26)[..., None]
    dirt = np.clip(noise(h, W, seed + 1, 1, .5, 1.6) - .56, 0, 1) * 2.0
    c = c * (1 - dirt[..., None] * .55) + rgb("#7A3E10") * dirt[..., None] * .55
    r = np.random.default_rng(seed)
    for _ in range(h // 9):  # scratches
        px, py, n = int(r.integers(4, W - 30)), int(r.integers(20, h - 4)), int(r.integers(4, 22))
        s = r.choice([-1, 0, 0, 1])
        for k in range(n):
            q = py + int(k * s * .3)
            if 0 < q < h - 1 and px + k < W:
                c[q, px + k] = rgb("#8A5A20")
                c[q + 1, px + k] = c[q + 1, px + k] * .5 + rgb("#FFE48A") * .5
    return c


def rivet(s, x, y, size=5):
    d = disc(size + 2, size + 2)
    s.mask(x, y + 1, cover(d) * .55, "#5A3206")
    d = disc(size, size)
    s.put(x + 1, y, small(lit(dome(d, size / 2), HULL, ambient=.40, diffuse=.75, gloss=.75, shine=14, sky=.2), d))


def hull(s, y, h, seed, top=14, bottom=4, rivets=True):
    a, b = rounded(W, h * 2, top)[:h * SS], rounded(W, h * 2, bottom)[h * SS:]
    d = np.minimum(a, b)
    s.put(0, y, small(lit(dome(d, 6), np.repeat(np.repeat(paint(h, seed), SS, 0), SS, 1), ambient=.52, diffuse=.68, gloss=.30, shine=20, sky=.22), d))
    s.mask(0, y, small(blank(d), np.minimum(d, 1 - d))[1], INK)
    if rivets:  # the plate is riveted along its edges; the drops of rust run down from the rivets
        for k in range(8, W - 10, 18):
            if 30 < k < W - 40 and y == 0:
                continue
            rivet(s, k, y + h - 8, 4)


def name_plate(s, y, name, lit_up):
    """A cast plate held by two screws."""
    m = letters(name, "ostry-waski-11-b", 11, 2)
    w = m.shape[1] + 34
    x = (W - w) // 2
    d = rounded(w, 15, 4)
    s.mask(x, y + 2, cover(d), INK)
    d = rounded(w, 15, 4, 1)
    s.put(x, y + 2, small(lit(dome(d, 1.6), "#3E3A34" if not lit_up else "#6A6354", ambient=.5, diffuse=.7, gloss=.3, sky=.15), d))
    s.mask(x + 18, y + 6, m, "#000000")
    s.mask(x + 17, y + 5, m, "#FFFFFF" if lit_up else "#F2D680")
    for sx in (x + 5, x + w - 11):
        d = disc(6, 6)
        s.put(sx, y + 6, small(lit(dome(d, 2.2), BRASS2, gloss=.7, shine=16), d))
        s.hline(sx + 1, y + 9, 4, BRASS3)


def ring(s, x, y, size, thick=7, bolts=8):
    """The brass ring of a porthole. Returns how much of every pixel lies behind the glass."""
    d = disc(size + 4, size + 4)
    s.mask(x - 1, y, cover(d) * .5, "#3A2404")
    d = disc(size, size)
    s.mask(x, y, cover(d), INK)
    d = disc(size, size, .9)
    inner = thick - d
    band = np.minimum(d, inner)
    hm = np.sqrt(np.maximum((thick / 2) ** 2 - (np.clip(d, 0, thick) - thick / 2) ** 2, 0)) * .8
    s.put(x, y, small(lit(hm, BRASS2, ambient=.38, diffuse=.80, gloss=.95, shine=16, sky=.18), np.minimum(d, inner + 1)))
    s.mask(x, y, cover(np.minimum(d - thick + 1, thick + 1.2 - d + .4)), INK)
    c = size / 2
    for k in range(bolts):
        a = (k + .5) / bolts * 2 * np.pi
        bx, by = c + np.sin(a) * (c - thick / 2 - .4), c - np.cos(a) * (c - thick / 2 - .4)
        e = disc(4, 4)
        s.mask(x + int(round(bx - 1.5)), y + int(round(by - 1)), cover(e), BRASS3)
        e = disc(3, 3)
        s.put(x + int(round(bx - 1.5)), y + int(round(by - 1.5)), small(lit(dome(e, 1.5), BRASS1, gloss=.6, shine=12), e))
    return cover(disc(size, size, .9) - thick)


def water(w, h, seed=3, deep=1.0):
    """Looking out: light from above that fades with the depth, specks, a few bubbles."""
    y, x = np.mgrid[0:h, 0:w]
    t = (y / h)[..., None]
    c = rgb("#0E5A66") * (1 - t) ** 1.4 + rgb(SEA) * (1 - (1 - t) ** 1.4)
    rays = noise(h, w, seed, 1.2, .15, 1.4)
    c = c + ((rays - .45) * 46 * (1 - y / h))[..., None] * np.array([.35, 1, .95])
    r = np.random.default_rng(seed)
    for _ in range(w * h // 420):
        c[int(r.integers(0, h)), int(r.integers(0, w))] += np.array([24, 60, 56])
    return np.clip(c * deep, 0, 255)


def window_plate(s, x, y, w, h, radius=8, thick=4, seed=5, deep=.62):
    """A long porthole."""
    d = rounded(w + 2 * thick + 4, h + 2 * thick + 4, radius + thick + 2)
    s.mask(x - thick - 1, y - thick, cover(d) * .5, "#3A2404")
    d = rounded(w + 2 * thick, h + 2 * thick, radius + thick)
    s.mask(x - thick, y - thick, cover(d), INK)
    e = rounded(w + 2 * thick, h + 2 * thick, radius + thick, .9)
    hm = np.sqrt(np.maximum((thick / 2) ** 2 - (np.clip(e, 0, thick) - thick / 2) ** 2, 0))
    s.put(x - thick, y - thick, small(lit(hm, BRASS2, ambient=.40, diffuse=.80, gloss=.95, shine=14, sky=.18), np.minimum(e, thick - e)))
    g = rounded(w, h, radius)
    m = cover(g)
    s.mask(x, y, m, INK)
    g = rounded(w, h, radius, .8)
    m = cover(g)
    s.paste(x, y, water(w, h, seed, deep), m)
    yy, xx = np.mgrid[0:h, 0:w]
    s.mask(x, y, m * (yy < 5) * (xx > 6) * (xx < w * .55 - yy * 3) * .22, "#DFFFF8")
    s.mask(x, y, m * (yy < 2) * .45, "#000000")


def gauge(lit_up):
    """The depth gauge without its needle: 0 at half past seven, the sea bed at half past four."""
    s = Sheet(DIAL, DIAL)
    s.alpha = np.zeros((DIAL, DIAL))
    m = ring(s, 0, 0, DIAL, 8, 12)
    yy, xx = np.mgrid[0:DIAL, 0:DIAL]
    c = DIAL / 2
    dx, dy = xx + .5 - c, yy + .5 - c
    far = np.hypot(dx, dy)
    face = np.zeros((DIAL, DIAL, 3)) + rgb("#0C1512")
    face += (np.clip(1 - far / 40, 0, 1) ** 1.5 * (46 if lit_up else 26))[..., None] * np.array([.25, .75, .6])
    s.paste(0, 0, face, m)
    ang = (np.degrees(np.arctan2(dx, -dy)) + 135) / 270
    band = (far > 32.5) & (far < 36) & (ang >= 0) & (ang <= 1)
    s.mask(0, 0, band * (ang < .75) * 1.0, "#1E5A4C")
    s.mask(0, 0, band * (ang >= .75) * 1.0, "#A02410")
    for k in range(41):
        a = np.radians(-135 + 270 * k / 40)
        for q in np.arange(29.5 if k % 10 == 0 else 32 if k % 5 == 0 else 33.5, 36, .3):
            s.fill(int(c + np.sin(a) * q), int(c - np.cos(a) * q), 1, 1, GLOW if k % 5 == 0 else "#4FA88A")
    for t, k in (("0", 0), ("2", 10), ("4", 20), ("6", 30), ("8", 40)):
        a = np.radians(-135 + 270 * k / 40)
        g = letters(t)
        s.mask(int(round(c + np.sin(a) * 23.5 - g.shape[1] / 2)), int(round(c - np.cos(a) * 23.5 - 2.5)), g, GLOW)
    s.text(DIAL // 2 + 1, 33, "DEPTH", "#4FA88A", anchor="m")
    return s, m


def needle(s, v, m):
    """Drawn anew for every position, pixel by pixel."""
    c = DIAL / 2
    a = np.radians(-135 + 270 * v)
    ux, uy = np.sin(a), -np.cos(a)
    y, x = grid(DIAL, DIAL)[::-1]
    along = (x - c) * ux + (y - c) * uy
    off = np.abs((x - c) * -uy + (y - c) * ux)
    shape = lambda grow: np.minimum(np.minimum(along + 9, 29.5 - along), 2.1 + grow - np.clip(along, 0, 40) * .045 - off)
    s.mask(1, 2, cover(shape(0))[:-2, :-1] * .55, "#000000")
    s.mask(0, 0, cover(shape(.9)), "#3A0800")
    s.mask(0, 0, cover(shape(0)), "#FF4A1C")
    s.mask(0, 0, cover(np.minimum(shape(-.9), ((x - c) * -uy + (y - c) * ux) * (1 if ux * .6 + -uy * .4 > 0 else 1))), "#FFB08A")
    d = disc(13, 13)
    s.put(int(c) - 6, int(c) - 6, small(lit(dome(d, 4), BRASS2, gloss=.9, shine=14), d))
    s.hline(int(c) - 3, int(c), 7, BRASS3)
    # the drum counter in the gap below
    x, y, w, h = 17, 65, 58, 19
    e = rounded(w, h, 3)
    s.mask(x, y, cover(e), INK)
    e = rounded(w, h, 3, 1)
    s.put(x, y, small(lit(dome(e, 2), BRASS2, ambient=.42, diffuse=.75, gloss=.9, shine=14, sky=.18), e))
    s.fill(x + 2, y + 2, w - 4, h - 4, "#000000")


@thing
def enamel(s, name, down):
    """A push button of white enamel in a brass collar."""
    x, y, w, h = rect(name)
    d = disc(w, h)
    s.mask(x, y, cover(d), INK)
    d = disc(w, h, .9)
    hm = np.sqrt(np.maximum(9 - (np.clip(d, 0, 6) - 3) ** 2, 0)) * .8
    s.put(x, y, small(lit(hm, BRASS2, ambient=.4, diffuse=.8, gloss=.9, shine=14, sky=.18), np.minimum(d, 6.5 - d)))
    s.mask(x, y, cover(np.minimum(d - 5, 7.6 - d)), INK)
    c = {"stop": "#C62A14"}.get(name, "#ECE4CC")
    e = d - 6.6
    k = 1 if down else 0
    face = lit(dome(e, 5) * (-.5 if down else 1), c, ambient=.55, diffuse=.55 if not down else .35, gloss=.75 if not down else .1, shine=30, sky=.10)
    s.put(x, y, small(face * (.82 if down else 1), e))
    rows = ICONS[name].strip("\n").split("\n")
    s.icon(x + (w - len(rows[0])) // 2 + k, y + (h - len(rows)) // 2 + k, ICONS[name].replace(".", " "), "#FFF6E0" if name == "stop" else "#1C2A2C", shade=None if name == "stop" else ("#FFFFFF" if not down else None))


def plate(s, r, down=False, c="#ECE4CC", radius=3):
    x, y, w, h = r
    d = rounded(w, h, radius)
    s.mask(x, y, cover(d), INK)
    d = rounded(w, h, radius, 1)
    p = lit(dome(d, 1.8) * (-1 if down else 1), c, ambient=.56, diffuse=.52, gloss=.25, shine=20, sky=.08)
    s.put(x, y, small(p * (.86 if down else 1), d))
    return 1 if down else 0


@thing
def text_button(s, name, label, down, led=None):
    x, y, w, h = r = rect(name)
    k = plate(s, r, down and led is None)
    if led is None:
        s.text(x + w // 2 + k, y + (h - 5) // 2 + k, label, "#1C2A2C", anchor="m", shade=None if down else "#FFFFFF")
        return
    signal(s, x + 4, y + (h - 8) // 2, 8, led)
    s.text(x + 13 + (w - 17) // 2, y + (h - 5) // 2, label, "#1C2A2C", anchor="m", shade="#FFFFFF")


def signal(s, x, y, size, on):
    d = disc(size, size)
    s.mask(x, y, cover(d), "#4A3410")
    d = disc(size, size, .9)
    s.put(x, y, small(gel(d, "#2CE08A" if on else "#0E4A36", size * .3, glow=1.25 if on else .1, cap=.75), d))


@thing
def groove(s, r, filled, vertical=False, center=False):
    """Vertical ones are ballast tanks: a tube with water in it. The others are slots with a lit line."""
    x, y, w, h = r
    if vertical:
        cx = x + w // 2
        for k in range(0, h - 10, 8):
            s.hline(cx - 9, y + 5 + k, 4, "#5A3806")
            s.hline(cx + 5, y + 5 + k, 4, "#5A3806")
            s.hline(cx - 9, y + 6 + k, 4, "#FFD76A")
            s.hline(cx + 5, y + 6 + k, 4, "#FFD76A")
        d = rounded(10, h, 5)
        s.mask(cx - 5, y, cover(d), INK)
        m = cover(rounded(10, h, 5, 1))
        s.hgrad(cx - 5, y, 10, h, ["#0A4A5A", "#1488A0", "#48D0DC", "#BFFFFA", "#2AA8BC", "#0A5A70"] if filled else ["#0A1A20", "#12262C", "#20383E", "#5A7A7E", "#16282E", "#0A161A"], m)
        if filled:
            q = np.random.default_rng(x)
            for _ in range(6):
                s.fill(cx - 3 + int(q.integers(0, 5)), y + int(q.integers(5, h - 5)), 1, 1, "#E8FFFC")
        return
    cy = y + h // 2
    d = rounded(w, 9, 4)
    s.mask(x, cy - 4, cover(d), INK)
    s.mask(x, cy - 4, cover(np.minimum(rounded(w, 9, 4), 1 - rounded(w, 9, 4))) * (np.arange(9)[:, None] > 5), "#FFD76A")
    s.vgrad(x + 1, cy - 3, w - 2, 7, ["#0A4A5A", "#1488A0", "#48D0DC", "#BFFFFA", "#48D0DC", "#1488A0", "#0A4A5A"] if filled else ["#060A0C", "#0C1418", "#141E22", "#141E22", "#1A262A", "#1C2A2E", "#22343A"], cover(rounded(w - 2, 7, 3)))


def panel(down, bare=False):
    s = Sheet()
    s.bare = bare
    s.alpha = np.zeros((s.h, s.w))
    # ------------------------------------------------------------- player
    hull(s, 0, LAYOUT["player"]["height"], 11, rivets=False)
    name_plate(s, 0, "FACEPLATE", down)
    with part(s):
        for n, art, dy in (("menu", "menu", 4), ("skins", "eject", 3)):
            x, y, w, h = r = rect(n)
            k = plate(s, r, down)
            s.icon(x + 8 + k, y + dy + k, ICONS[art].replace(".", " "), "#1C2A2C" if n == "menu" else "#A02410")
    with part(s):
        x, y, w, h = rect("seek")
        g, m = gauge(down)
        needle(g, 0, m)
        s.put(x, y, (g.a, g.alpha))
    window_plate(s, 104, 24, 108, 41, 6, 4, 5)
    window_plate(s, 104, 76, 157, 36, 6, 4, 7)
    s.hline(107, 91, 151, "#0E5A5E")
    for k in range(107, 258, 15):  # the scale of the echo sounder
        s.vline(k, 107, 4, "#0E5A5E")
    with part(s):
        x, y, w, h = rect("cover")
        glass = ring(s, x, y, w, 5, 8)
        s.paste(x, y, water(w, h, 9, .8), glass)
        fish(s, x + 15, y + 20)
        yy, xx = np.mgrid[0:h, 0:w]
        s.mask(x, y, glass * (np.hypot(xx - w * .36, yy - h * .30) < 7) * .20, "#FFFFFF")
    groove(s, rect("volume"), down)
    groove(s, rect("balance"), down, center=True)
    text_button(s, "eqToggle", "EQ", down, led=down)
    text_button(s, "listToggle", "PL", down, led=down)
    for name in KEYS:
        enamel(s, name, down)
    text_button(s, "shuffle", "SHUF", down, led=down)
    text_button(s, "repeat", "REP", down, led=down)
    # ------------------------------------------------------------- equalizer
    oy = ORIGIN["eq"]
    hull(s, oy, LAYOUT["eq"]["height"], 23, top=4, rivets=False)
    name_plate(s, oy, "BALLAST", down)
    for k in (8, 26, 44, 62, 202, 220, 238, 256):
        rivet(s, k, oy + 7, 4)
    text_button(s, "eqOn", "ON", down, led=down)
    text_button(s, "presets", "PRESETS", down)
    with part(s):
        x, y, w, h = rect("curve")
        window_plate(s, x + 3, y + 3, w - 6, h - 6, 3, 3, 13, .5)
    names = ["preamp"] + [f"band{i}" for i in range(10)]
    for name in names:
        groove(s, rect(name), down, vertical=True)
    for label, name in zip(["PRE", "60", "170", "310", "600", "1K", "3K", "6K", "12K", "14K", "16K"], names):
        x, y, w, h = rect(name)
        s.text(x + w // 2, y + h + 3, label, "#2A1602", anchor="m", shade="#FFD76A")
    # ------------------------------------------------------------- playlist
    oy, body, foot = ORIGIN["listTitle"], LAYOUT["list"]["body"], LAYOUT["list"]["footer"]
    hull(s, oy, LAYOUT["list"]["title"] + body + foot, 37, top=4, bottom=14, rivets=False)
    name_plate(s, oy, "LOG BOOK", down)
    for k in (8, 26, 44, 62, 202, 220, 238, 256):
        rivet(s, k, oy + 7, 4)
    y = ORIGIN["listBody"]
    s.a[y:y + body] = s.a[y + 20:y + 80].mean(0)
    s.alpha[y:y + body] = 1
    for x, c in ((3, INK), (4, BRASS1), (5, BRASS2), (6, BRASS3), (7, INK), (262, INK), (263, BRASS1), (264, BRASS2), (265, BRASS3), (266, INK)):
        s.vline(x, y, body, c)
    s.fill(8, y, 254, body, flat("#082029"))
    s.fill(3, y, 264, 1, INK); s.fill(4, y + 1, 262, 1, BRASS1); s.fill(5, y + 2, 260, 1, BRASS3); s.fill(7, y + 3, 256, 1, INK)
    f = ORIGIN["listFooter"]
    for k, c in enumerate((INK, BRASS1, BRASS2, BRASS3, INK)):
        s.hline(3 + max(0, 1 - k), f + k, 264 - 2 * max(0, 1 - k), c)
    for name, label in (("library", "LIBRARY"), ("add", "ADD"), ("remove", "REMOVE"), ("save", "LISTS")):
        text_button(s, name, label, down)
    with part(s):
        x, y, w, h = rect("total")
        window_plate(s, x + 3, y + 3, w - 6, h - 6, 4, 3, 17, .5)
    return s


def fish(s, x, y):
    """Somebody lives down there."""
    s.icon(x, y, """
#....#####...
##..#######..
.##########o#
..###########
.##########..
##..######...
#....###.....
""".replace(".", " ").replace("o", " "), "#2F98A0")


def glyph_strip(chars, width):
    s = Sheet(sum(width(c) for c in chars), 13)
    s.alpha = np.zeros((13, s.w))
    x = 0
    for c in chars:
        w = width(c)
        if c == ":":
            s.fill(x + 1, 4, 2, 2, GLOW); s.fill(x + 1, 8, 2, 2, GLOW)
        elif c != " ":
            s.vgrad(x, 0, w - 1, 13, ["#050505", "#2A2A28", "#4A4A46", "#55554F", "#4A4A46", "#2A2A28", "#050505"])
            m = letters(c, "ostry-gro-11", 11)
            s.mask(x + (w - 1 - m.shape[1]) // 2 + (1 if c == "1" else 0), 3 if c != "-" else 3, m, "#FFFFF0")
        x += w
    im = Image.fromarray(np.round(np.clip(s.a, 0, 255)).astype(np.uint8), "RGB")
    im.putalpha(Image.fromarray(np.round(s.alpha * 255).astype(np.uint8), "L"))
    return im


def float_ring(s, x, y, w, h):
    d = rounded(w, h, 4)
    s.mask(x, y, cover(d), INK)
    d = rounded(w, h, 4, 1)
    s.put(x, y, small(lit(dome(d, 3.4), BRASS2, ambient=.42, diffuse=.75, gloss=.95, shine=14, sky=.2), d))


def window():
    s = Sheet(W, 64, "#A87408")
    s.alpha = np.zeros((64, W))
    s.alpha[:34] = 1
    t = Sheet(W, 80)
    t.alpha = np.zeros((80, W))
    hull(t, 0, 80, 51, top=1, bottom=1, rivets=False)
    s.a[:18] = t.a[:18]
    s.a[14:18] = np.repeat(np.array([rgb(c) for c in ("#7A4E08", "#FFE48A", "#7A4E08", INK)])[:, None], W, 1)
    b = np.zeros((16, W, 3)) + rgb("#173A44")  # inside the cabin the walls are dark green
    b += ((noise(16, W, 5, .5, 1, .9) - .5) * 9)[..., None]
    s.a[18:34] = b
    for x, c in ((0, INK), (1, "#3E7480"), (W - 2, "#0A1E24"), (W - 1, INK)):
        s.vline(x, 18, 16, c)
    plate(s, (0, 36, 48, 24))
    plate(s, (50, 36, 48, 24), True)
    s.fill(100, 36, 48, 24, INK)
    s.bevel(101, 37, 46, 22, BRASS3, BRASS1)
    s.fill(102, 38, 44, 20, flat("#082029"))
    signal(s, 150, 36, 12, False)
    signal(s, 164, 36, 12, True)
    float_ring(s, 178, 36, 10, 24)
    for x, full in ((190, False), (230, True)):
        groove(s, (x, 36, 38, 9), full)
    return s


def strip():
    s = Sheet(W, STRIP, "#A87408")
    s.alpha = np.zeros((STRIP, W))
    colors = {"text": "#A8E4D8", "dim": "#5C9C98", "playing": "#FFE07A", "selection": "#14586A", "display": GLOW, "accent": "#2CE08A", "low": "#1A9C8A", "mid": "#48E0C0", "high": "#E8FFF4"}
    w = LAYOUT["well"]
    for k, c in colors.items():
        s.fill(LAYOUT["wells"][k]["x"], w["y"], w["w"], w["h"], c)
    for name, k in LAYOUT["knobs"].items():
        x, y, kw, kh = k["x"], k["y"], k["w"], k["h"]
        if name == "seek":
            continue  # its needle is part of the pictures
        float_ring(s, x, y, kw, kh)
        if name == "eq":
            s.hline(x + 3, y + kh // 2 - 1, kw - 6, BRASS3); s.hline(x + 3, y + kh // 2, kw - 6, BRASS1)
        else:
            for q in (-3, 0, 3):
                s.vline(x + kw // 2 + q - 1, y + 4, kh - 8, BRASS3); s.vline(x + kw // 2 + q, y + 4, kh - 8, BRASS1)
    return s


def film():
    """The gauge with its needle in every position, one under the other."""
    out = []
    bare, m = gauge(True)
    for k in range(FRAMES):
        g = Sheet(DIAL, DIAL)
        g.a, g.alpha = bare.a.copy(), bare.alpha.copy()
        needle(g, k / (FRAMES - 1), m)
        im = g.image(dither=0)
        out.append(im)
    f = Image.new("RGBA", (DIAL, DIAL * FRAMES))
    for k, im in enumerate(out):
        f.paste(im, (0, k * DIAL))
    return f.quantize(160, method=Image.Quantize.FASTOCTREE)


if __name__ == "__main__":
    chars = "0123456789-: "
    width = lambda c: 4 if c == ":" else 11
    art = [panel(False).image(), panel(True).image(), strip().image(), window().image(), panel(False, True).image()]
    if len(sys.argv) > 1:
        sheet(sys.argv[1], *art[:4])
    save("bathyscaphe", *art[:3], {
        "format": 1, "name": "Bathyscaphe", "author": "Faceplate", "license": "CC0-1.0",
        "fonts": {
            "display": {"file": "ostry-waski-11-b.ttf", "size": 11}, "small": {"file": "silkscreen.ttf", "size": 8}, "list": {"file": "ostry-waski-11.ttf", "size": 11},
            "clock": {"glyphs": "clock.png", "chars": chars, "widths": [width(c) for c in chars]},
        },
        "frames": {"seek": {"file": "gauge.png", "count": FRAMES}},
        "spectrum": ["#%02X%02X%02X" % tuple(int(v) for v in c) for c in ramp(["#126A6A", "#1FB49C", "#5CF0C8", "#E8FFF4"], 16)],
    }, {"clock.png": glyph_strip(chars, width), "window.png": art[3], "bare.png": art[4], "gauge.png": film()})
