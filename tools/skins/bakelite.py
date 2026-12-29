# SPDX-License-Identifier: CC0-1.0
"""Bakelite: a valve radio from before the war, as somebody rendered it in 2001. The position in a track is the needle on its dial."""
import sys
import numpy as np
from PIL import Image, ImageDraw
from pixels import *
from relief import *

INK, BRASS1, BRASS2, BRASS3 = "#120804", "#FFE9A6", "#C99A45", "#6B4513"
AMBER, AMBER_OFF, GLASS = "#FFB43C", "#3A1E08", "#190D05"
KEYS = ("previous", "play", "pause", "stop", "next")
H = arrange(
    elements={
        "seek": {"x": 14, "y": 82, "w": 242, "h": 24}, "volume": {"y": 111, "w": 112, "x": 10}, "balance": {"y": 111, "x": 128, "w": 62}, "eqToggle": {"y": 111}, "listToggle": {"y": 111},
        **{n: {"x": 8 + 39 * i, "y": 130, "w": 38, "h": 37} for i, n in enumerate(KEYS)},
        "curve": {"pad": 4}, "total": {"pad": 4},
        "shuffle": {"y": 131}, "repeat": {"y": 149}, "subtitle": {"y": 66},
    },
    knobs={"seek": {"x": 178, "y": 4, "w": 7, "h": 24}, "volume": {"x": 208, "y": 4, "w": 16, "h": 16}, "eq": {"x": 234, "y": 5, "w": 18, "h": 12}},
)
blank = lambda d: np.zeros((*d.shape, 3))
cover = lambda d: small(blank(d), d)[1]


def moulded(h, seed):
    """Bakelite: wood flour in dark resin, stirred before it set."""
    warp = noise(h, W, seed, 1.0, 1.0, 1.7) * 9
    grain = noise(h, W, seed + 1, .35, 2.2, 1.35)
    y, x = np.mgrid[0:h, 0:W]
    swirl = grain[(y + warp * 2).astype(int) % h, (x + warp * 5).astype(int) % W]
    t = np.clip((swirl - .30) * 1.7, 0, 1)[..., None]
    c = rgb("#2A1008") * (1 - t) + rgb("#7A3A18") * t
    return c + (np.clip(swirl - .78, 0, 1) * 260)[..., None] * np.array([1, .55, .25])


def case(s, y, h, seed, top=16, bottom=3, flutes=True):
    a, b = rounded(W, h * 2, top)[:h * SS], rounded(W, h * 2, bottom)[h * SS:]
    d = np.minimum(a, b)
    hm = dome(d, 9)
    if flutes:  # two grooves pressed into the shoulders
        for k in (12.5, 16.5):
            hm = hm - 1.1 * np.exp(-((d - k) / .9) ** 2)
    wood = np.repeat(np.repeat(moulded(h, seed), SS, 0), SS, 1)
    pic = lit(hm, wood, ambient=.50, diffuse=.72, gloss=.55, shine=24, sky=.30)
    p, c = small(pic, d)
    s.put(0, y, (p, c))
    s.mask(0, y, small(blank(d), np.minimum(d, 1 - d))[1], INK)


def emblem(s, y, name, lit_up):
    """Cast brass letters on a bar that runs across the front."""
    m = letters(name, "ostry-waski-13", 13, 2)
    x = (W - m.shape[1]) // 2
    for a, b in ((38, x - 7), (x + m.shape[1] + 6, W - 38)):
        for k, c in ((0, INK), (1, BRASS1), (2, BRASS2), (3, BRASS3), (4, INK)):
            s.hline(a, y + 7 + k, b - a, c)
    s.mask(x + 1, y + 6, m, INK)
    s.mask(x, y + 5, m, BRASS2)
    rows = np.linspace(1, 0, m.shape[0])[:, None] ** 1.4
    s.mask(x, y + 5, m * rows, "#FFFFFF" if lit_up else BRASS1)


def brass_frame(s, x, y, w, h, radius):
    """A drawn brass strip around a window."""
    d = rounded(w + 8, h + 8, radius + 4)
    s.mask(x - 4, y - 4, cover(d), INK)
    d = rounded(w + 8, h + 8, radius + 4, 1)
    s.put(x - 4, y - 4, small(lit(dome(d, 1.6) + dome(rounded(w + 8, h + 8, radius + 4, 1) * 1.0, 3) * .4, BRASS2, ambient=.4, diffuse=.75, gloss=.9, shine=18, sky=.2), d))
    d = rounded(w + 2, h + 2, radius)
    s.mask(x - 1, y - 1, cover(d), INK)


def dial(s, x, y, w, h, radius=8, bulb=True):
    """Smoked glass with a bulb behind its lower edge."""
    brass_frame(s, x, y, w, h, radius)
    d = rounded(w, h, radius - 1)
    m = cover(d)
    yy, xx = np.mgrid[0:h, 0:w]
    glow = np.exp(-((yy - h) / (h * .62)) ** 2) * (.55 + .45 * np.exp(-((xx - w / 2) / (w * .42)) ** 2)) if bulb else np.zeros((h, w))
    s.paste(x, y, rgb(GLASS)[None, None] + glow[..., None] * np.array([74, 34, 5]), m)
    s.mask(x, y, m * (yy < 2) * .6, "#000000")
    # the curved glass mirrors the lamp of the room
    s.mask(x, y, m * (yy > 2) * (yy < 11 - ((xx - w * .4) / w * 7) ** 2) * .07, "#FFFFFF")


CITIES = ("OSLO", "PRAHA", "WIEN", "ROMA", "PARIS", "LONDON")


@thing
def scale(s, down):
    """The tuning scale: what the needle has passed is lit."""
    x, y, w, h = rect("seek")
    s.vgrad(x, y, w, h, [(0, "#6B3206"), (2, "#C86F12"), (7, "#F2A02A"), (h * .55, "#FFC868"), (h - 5, "#F0962A"), (h - 1, "#9A4E0C")] if down else [(0, "#2A1204"), (2, "#5A2C08"), (h * .5, "#8A4A12"), (h - 4, "#6A360C"), (h - 1, "#3A1A05")])
    s.frame(x, y, w, h, INK)
    ink = "#3A1602" if down else "#200D03"
    wide = [letters(c).shape[1] for c in CITIES]
    gap = (w - 10 - sum(wide)) / (len(CITIES) - 1)
    for i, c in enumerate(CITIES):
        s.text(x + 5 + int(round(sum(wide[:i]) + i * gap)), y + 4, c, ink)
    for i in range(0, 47):
        long = i % 5 == 0
        s.vline(x + 4 + i * 5 + i // 12, y + (13 if long else 16), 8 if long else 5, ink)
    s.hline(x + 3, y + h - 3, w - 6, ink)


def ivory(s, r, down, radius=3, front=6):
    """A key: the top you press and, below it, its rounded front."""
    x, y, w, h = r
    s.fill(x, y, w, h, INK)
    k = 2 if down else 0
    d = rounded(w - 2, h - 2 - k, radius)
    yy = (np.arange((h - 2 - k) * SS) + .5) / SS
    edge = h - 2 - k - front
    hm = dome(d, 1.6)
    p, m = small(lit(hm, "#EFE0BE", ambient=.55, diffuse=.55, gloss=.35, shine=30, sky=.1), d)
    t = np.arange(h - 2 - k)[:, None, None]
    p = np.where(t >= edge, p * (.80 - .30 * (t - edge) / max(1, front)), p * (1.02 - .06 * t / h))
    if edge > 0:
        p[edge - 1] = np.minimum(255, p[edge - 1] * 1.12)
    s.put(x + 1, y + 1 + k, (p * (.80 if down else 1), m))
    if down:
        s.fill(x + 1, y + 1, w - 2, 1, "#000000")
    return k


@thing
def key(s, name, down):
    x, y, w, h = r = rect(name)
    k = ivory(s, r, down, 4, 9)
    rows = ICONS[name].strip("\n").split("\n")
    s.icon(x + (w - len(rows[0])) // 2, y + (h - 9 - len(rows)) // 2 + 1 + k, ICONS[name].replace(".", " "), "#4A2208", shade="#FFF8E4" if not down else None)


def jewel(s, x, y, on, size=8):
    """A faceted glass stone in a brass ring."""
    d = disc(size, size)
    s.mask(x, y, cover(d), "#3A1C08")
    d = disc(size, size, .9)
    s.put(x, y, small(gel(d, "#FF8A10" if on else "#5A1E08", 2.6, glow=1.3 if on else .15, cap=.6), d))


@thing
def text_button(s, name, label, down, led=None):
    x, y, w, h = r = rect(name)
    k = ivory(s, r, down and led is None, 3, 3)
    ty = y + (h - 5) // 2 - 1
    if led is None:
        s.text(x + w // 2, ty + k, label, "#4A2208", anchor="m", shade=None if down else "#FFF8E4")
        return
    jewel(s, x + 4, y + (h - 9) // 2, led)
    s.text(x + 13 + (w - 17) // 2, ty, label, "#4A2208", anchor="m", shade="#FFF8E4")


@thing
def groove(s, r, filled, vertical=False, center=False):
    """A slot in a brass plate; a lit filament shows how far."""
    x, y, w, h = r
    if vertical:
        cx = x + w // 2
        for k in range(0, h - 10, 8):
            s.hline(cx - 8, y + 5 + k, 4, BRASS3)
            s.hline(cx + 4, y + 5 + k, 4, BRASS3)
        s.fill(cx - 4, y, 8, h, INK)
        s.fill(cx - 3, y + 1, 6, h - 2, BRASS2)
        s.vline(cx - 3, y + 1, h - 2, BRASS1)
        s.vline(cx + 2, y + 1, h - 2, BRASS3)
        s.fill(cx - 2, y + 2, 4, h - 4, "#000000")
        s.hgrad(cx - 1, y + 3, 2, h - 6, ["#FFD27A", "#F08A10"] if filled else ["#1A0C04", "#2A1408"])
        return
    cy = y + h // 2
    s.fill(x, cy - 4, w, 9, INK)
    s.fill(x + 1, cy - 3, w - 2, 7, BRASS2)
    s.hline(x + 1, cy - 3, w - 2, BRASS1)
    s.hline(x + 1, cy + 3, w - 2, BRASS3)
    s.fill(x + 3, cy - 1, w - 6, 3, "#000000")
    s.vgrad(x + 3, cy - 1, w - 6, 3, ["#F08A10", "#FFE09A", "#F08A10"] if filled else ["#120702", "#2A1408", "#1A0C04"])


def cloth(s, x, y, w, h):
    """Speaker cloth, woven so that it repeats every 8 rows."""
    yy, xx = np.mgrid[0:h, 0:w]
    a = ((xx + yy) % 4 < 2) ^ ((xx - yy) % 8 < 2)
    c = np.where(a[..., None], rgb("#2A1A0C"), rgb("#1D1107"))
    c = np.where(((xx % 8 == 3) & (yy % 2 == 0))[..., None], rgb("#36220F"), c)
    s.paste(x, y, c)


def panel(down, bare=False):
    s = Sheet()
    s.bare = bare
    s.alpha = np.zeros((s.h, s.w))
    # ------------------------------------------------------------- player
    case(s, 0, LAYOUT["player"]["height"], 40, top=18)
    emblem(s, 0, "FACEPLATE", down)
    with part(s):
        for n, art, dy in (("menu", "menu", 3), ("skins", "eject", 2)):
            x, y, w, h = r = rect(n)
            k = ivory(s, r, down, 3, 2)
            s.icon(x + 8, y + dy + k, ICONS[art].replace(".", " "), "#4A2208")
    dial(s, 12, 24, 246, 82, 9)
    with part(s):
        cx, cy, _, _ = rect("clock")
        for gx in (8, 22, 41, 55):
            s.mask(cx + gx + 1, cy, digit("8"), AMBER_OFF)
        s.mask(cx + 36, cy, digit(":"), AMBER_OFF)
    for x0, y0, a, b in ((103, 28, 0, 50), (106, 64, 114, 0)):
        s.fill(x0, y0, a or 1, b or 1, "#5A3010")
    with part(s):
        x, y, w, h = rect("cover")
        s.frame(x - 1, y - 1, w + 2, h + 2, "#7A4A18")
    scale(s, down)
    groove(s, rect("volume"), down)
    groove(s, rect("balance"), down, center=True)
    text_button(s, "eqToggle", "EQ", down, led=down)
    text_button(s, "listToggle", "PL", down, led=down)
    for name in KEYS:
        key(s, name, down)
    text_button(s, "shuffle", "SHUFF", down, led=down)
    text_button(s, "repeat", "REPT", down, led=down)
    # ------------------------------------------------------------- equalizer
    oy = ORIGIN["eq"]
    case(s, oy, LAYOUT["eq"]["height"], 52, top=3, flutes=False)
    emblem(s, oy, "TONE", down)
    text_button(s, "eqOn", "ON", down, led=down)
    text_button(s, "presets", "PRESETS", down)
    with part(s):
        x, y, w, h = rect("curve")
        dial(s, x + 4, y + 4, w - 8, h - 8, 3, bulb=False)
    names = ["preamp"] + [f"band{i}" for i in range(10)]
    for name in names:
        groove(s, rect(name), down, vertical=True)
    for label, name in zip(["PRE", "60", "170", "310", "600", "1K", "3K", "6K", "12K", "14K", "16K"], names):
        x, y, w, h = rect(name)
        s.text(x + w // 2, y + h + 3, label, "#F4D9A0", anchor="m", shade=INK)
    # ------------------------------------------------------------- playlist
    oy, body, foot = ORIGIN["listTitle"], LAYOUT["list"]["body"], LAYOUT["list"]["footer"]
    case(s, oy, LAYOUT["list"]["title"] + body + foot, 61, top=3, bottom=12, flutes=False)
    emblem(s, oy, "PROGRAMME", down)
    y = ORIGIN["listBody"]
    s.a[y:y + body] = s.a[y + 20:y + 80].mean(0)
    s.alpha[y:y + body] = 1
    for x, c in ((4, INK), (5, BRASS1), (6, BRASS2), (7, INK), (262, INK), (263, BRASS2), (264, BRASS3), (265, INK)):
        s.vline(x, y, body, c)
    cloth(s, 8, y, 254, body)
    for k, c in enumerate((INK, BRASS1, BRASS2, INK)):
        s.hline(4 + min(k, 2), y - 4 + k, 262 - 2 * min(k, 2), c)
    f = ORIGIN["listFooter"]
    for k, c in enumerate((INK, BRASS2, BRASS3, INK)):
        s.hline(4 + max(0, 2 - k), f + k, 262 - 2 * max(0, 2 - k), c)
    for name, label in (("library", "LIBRARY"), ("add", "ADD"), ("remove", "REMOVE"), ("save", "LISTS")):
        text_button(s, name, label, down)
    with part(s):
        x, y, w, h = rect("total")
        dial(s, x + 4, y + 4, w - 8, h - 8, 4, bulb=True)
    return s


def digit(ch):
    """Numerals as they were engraved on dials: thin and wide strokes, 12 x 23, drawn with arcs."""
    if ch == ":":
        m = np.zeros((23, 5), bool)
        m[7:10, 1:4] = m[14:17, 1:4] = True
        return m
    S = 8
    im = Image.new("L", (12 * S, 23 * S))
    g = ImageDraw.Draw(im)
    t = int(2.6 * S)
    box = lambda x0, y0, x1, y1: (int(x0 * S), int(y0 * S), int(x1 * S) - 1, int(y1 * S) - 1)
    arc = lambda b, a0, a1: g.arc(box(*b), a0, a1, 255, t)
    line = lambda *p: g.line([(int(x * S), int(y * S)) for x, y in p], 255, t, joint="curve")
    if ch == "0": arc((0, 0, 12, 23), 0, 360)
    if ch == "1": line((2.6, 5), (6.6, 1.2), (6.6, 23))
    if ch == "2": arc((0, 0, 12, 12), 170, 395); line((10.0, 9.6), (1.2, 21.6)); line((0, 21.7), (12, 21.7))
    if ch == "3": arc((0, 0, 12, 12), 170, 440); arc((0, 10, 12, 23), 270, 530)
    if ch == "4": line((8.7, 23), (8.7, 1), (1.1, 15.7), (12, 15.7))
    if ch == "5": line((11, 1.3), (2.2, 1.3), (1.6, 10.4)); arc((0, 8.4, 12, 23), 215, 520)
    if ch == "6": arc((0, 9, 12, 23), 0, 360); line((1.3, 16), (2.2, 8.5), (8.6, 1))
    if ch == "7": line((0, 1.3), (10.8, 1.3), (4.2, 23))
    if ch == "8": arc((.8, 0, 11.2, 11.6), 0, 360); arc((0, 9.4, 12, 23), 0, 360)
    if ch == "9": arc((0, 0, 12, 14), 0, 360); line((10.7, 7), (9.8, 14.5), (3.4, 22))
    if ch == "-": line((2, 11.5), (10, 11.5))
    a = np.asarray(im).reshape(23, S, 12, S).mean((1, 3))
    return a > 118


def glyph_strip(chars, width):
    im = np.zeros((23, sum(width(c) for c in chars), 4), np.uint8)
    x = 0
    for c in chars:
        g = digit(c)
        im[:, x:x + g.shape[1]][g] = [*rgb(AMBER).astype(int), 255]
        im[:4, x:x + g.shape[1]][g[:4]] = [255, 224, 150, 255]
        x += width(c)
    return Image.fromarray(im, "RGBA")


def knob(s, x, y, w, h):
    """An ivory cap with a brass line."""
    d = rounded(w, h, 5)
    s.mask(x, y, cover(d), INK)
    d = rounded(w, h, 5, 1)
    s.put(x, y, small(lit(dome(d, 4), "#EADAB4", ambient=.42, diffuse=.7, gloss=.6, sky=.12), d))


def window():
    s = Sheet(W, 64, "#3A1A0C")
    s.alpha = np.zeros((64, W))
    s.alpha[:34] = 1
    t = Sheet(W, 64)
    t.alpha = np.ones((64, W))
    case(t, 0, 64, 77, top=2, bottom=2, flutes=False)
    s.a[:18] = t.a[:18]
    # the body repeats every 16 rows, so the swirls have to meet
    b = moulded(32, 90)[8:24]
    k = np.linspace(0, 1, 16)[:, None, None]
    b = b * (1 - np.abs(k - .5) * 1) + np.roll(b, 8, 0) * np.abs(k - .5)
    s.a[18:34] = (b.mean((0, 1)) * .75 + b * .25) * .62
    for x, c in ((0, INK), (1, "#8A5230"), (W - 2, "#1C0A04"), (W - 1, INK)):
        s.vline(x, 18, 16, c)
    for k, c in enumerate((BRASS1, BRASS2, BRASS3, INK)):
        s.hline(1, 14 + k, W - 2, c)
    ivory(s, (0, 36, 48, 24), False, 3, 4)
    ivory(s, (50, 36, 48, 24), True, 3, 4)
    s.fill(100, 36, 48, 24, INK)
    s.bevel(101, 37, 46, 22, BRASS3, BRASS2)
    s.fill(102, 38, 44, 20, flat("#211408"))
    for x, on in ((150, False), (164, True)):
        jewel(s, x, 36, on, 12)
    knob(s, 178, 36, 10, 24)
    for x, full in ((190, False), (230, True)):
        groove(s, (x, 36, 38, 9), full)
    return s


def strip():
    s = Sheet(W, STRIP, "#3A1A0C")
    s.alpha = np.zeros((STRIP, W))
    colors = {"text": "#F6B044", "dim": "#B07A30", "playing": "#FFF4D6", "selection": "#7A3208", "display": AMBER, "accent": "#FF9A1E", "low": "#C25A08", "mid": "#FF9A1E", "high": "#FFE09A"}
    w = LAYOUT["well"]
    for k, c in colors.items():
        s.fill(LAYOUT["wells"][k]["x"], w["y"], w["w"], w["h"], c)
    for name, k in LAYOUT["knobs"].items():
        x, y, kw, kh = k["x"], k["y"], k["w"], k["h"]
        if name == "seek":  # the needle, with its shadow on the glass
            s.mask(x + 5, y + 1, np.full((kh - 1, 1), .45), "#3A1602")
            s.fill(x + 2, y, 3, kh, "#C01808"); s.vline(x + 2, y, kh, "#FF7A5A"); s.vline(x + 4, y, kh, "#6A0A02")
            continue
        knob(s, x, y, kw, kh)
        if name == "eq":
            s.fill(x + 3, y + kh // 2 - 1, kw - 6, 1, BRASS3); s.fill(x + 3, y + kh // 2, kw - 6, 1, "#FFFFFF")
        else:
            s.vline(x + kw // 2 - 1, y + 4, kh - 8, BRASS3); s.vline(x + kw // 2, y + 4, kh - 8, "#FFFFFF")
    return s


if __name__ == "__main__":
    chars = "0123456789-: "
    width = lambda c: 5 if c == ":" else 14
    art = [panel(False).image(), panel(True).image(), strip().image(), window().image(), panel(False, True).image()]
    if len(sys.argv) > 1:
        sheet(sys.argv[1], *art[:4])
    save("bakelite", *art[:3], {
        "format": 1, "name": "Bakelite", "author": "Faceplate", "license": "CC0-1.0",
        "fonts": {
            "display": {"file": "ostry-waski-11-b.ttf", "size": 11}, "small": {"file": "ostry-sans-10.ttf", "size": 10}, "list": {"file": "ostry-gro-11.ttf", "size": 11},
            "clock": {"glyphs": "clock.png", "chars": chars, "widths": [width(c) for c in chars]},
        },
        "spectrum": ["#%02X%02X%02X" % tuple(int(v) for v in c) for c in ramp(["#8A3A04", "#D86A08", "#FF9A1E", "#FFC860", "#FFF0C0"], 16)], "tile": True,
    }, {"clock.png": glyph_strip(chars, width), "window.png": art[3], "bare.png": art[4]})
