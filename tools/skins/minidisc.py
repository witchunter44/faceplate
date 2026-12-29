# SPDX-License-Identifier: CC0-1.0
"""Minidisc: a silver portable from 2003. Behind a smoked window the disc really turns while music plays."""
import sys
import numpy as np
from PIL import Image
from pixels import *
from relief import *

INK, STEEL, LCD, LCD_OFF, BLUE = "#15181D", "#C3C8CF", "#CFE9FF", "#2A5FC0", "#2E8CFF"
KEYS = {"previous": (8, 142, 38), "play": (49, 138, 46), "pause": (98, 142, 38), "stop": (138, 142, 38), "next": (178, 142, 38)}
DISC, TURNS = 62, 16
H = arrange(
    player={"height": 188},
    elements={
        "state": {"x": 11, "y": 28, "w": DISC, "h": DISC},
        "song": {"x": 86, "y": 25, "w": 132}, "subtitle": {"x": 86, "y": 38, "w": 132, "h": 12}, "info": {"x": 86, "y": 52, "w": 132}, "info2": {"x": 86, "y": 61, "w": 132},
        "cover": {"x": 223, "y": 25, "w": 34, "h": 34}, "visual": {"x": 86, "y": 76, "w": 98, "h": 17}, "clock": {"x": 189, "y": 70, "w": 68, "h": 23},
        "seek": {"y": 101, "h": 16}, "volume": {"y": 119, "h": 16}, "balance": {"y": 119, "h": 16}, "eqToggle": {"y": 119}, "listToggle": {"y": 119},
        **{n: {"x": x, "y": y, "w": d, "h": d} for n, (x, y, d) in KEYS.items()},
        "shuffle": {"x": 219, "y": 143, "w": 44, "h": 17}, "repeat": {"x": 219, "y": 162, "w": 44, "h": 17},
        "curve": {"pad": 2}, "total": {"pad": 2},
    },
)
blank = lambda d: np.zeros((*d.shape, 3))
cover = lambda d: small(blank(d), d)[1]


def rows(stops, h, w):
    """A gradient at the finer grid of relief.py."""
    r = ramp([(p * SS if isinstance(p, (int, float)) and p >= 0 else p * SS, c) for p, c in stops], h * SS)
    return np.repeat(r[:, None], w * SS, 1)


def case(s, y, h, seed, top=10, bottom=3):
    a, b = rounded(W, h * 2, top)[:h * SS], rounded(W, h * 2, bottom)[h * SS:]
    d = np.minimum(a, b)
    base = rows([(0, "#F4F6F9"), (3, "#E2E6EB"), (h * .30, "#C9CED6"), (h * .52, "#DCE0E6"), (h * .56, "#BDC3CC"), (h - 8, "#AEB4BE"), (h - 1, "#8E949F")], h, W)
    # brushed sideways, very finely
    brush = np.repeat(np.repeat(noise(h, W, seed, 6, .12, .7), SS, 0), SS, 1)
    base = base + ((brush - .5) * 9)[..., None]
    s.put(0, y, small(base, d))
    line = lambda p, q: small(blank(d), np.minimum(d - p, q - d))[1]
    s.mask(0, y, line(0, 1), INK)
    s.mask(0, y, line(1, 2) * (np.arange(h)[:, None] < h - 6), "#FFFFFF")
    s.mask(0, y, line(1, 2) * (np.arange(h)[:, None] >= h - 3), "#747A86")


def title(s, y, name, more, lit_up):
    s.text(38 if y == 0 else 10, y + 6, name, "#FFFFFF", "ostry-sans-10", 10)
    n = s.text(38 if y == 0 else 10, y + 5, name, "#2C6CCB" if lit_up else "#343A45", "ostry-sans-10", 10)
    a, b = (38 if y == 0 else 10) + n + 6, (W - 38 if y == 0 else W - 10) - letters(more).shape[1] - 6
    s.text(b + 6, y + 8, more, "#FFFFFF")
    s.text(b + 6, y + 7, more, "#6A717E")
    s.hline(a, y + 9, b - a, "#8D93A0")
    s.hline(a, y + 10, b - a, "#FFFFFF")


def screen(s, x, y, w, h, radius=5):
    """Backlit blue: a black surround, lines one pixel apart, a cool reflection over the upper part."""
    d = rounded(w + 6, h + 6, radius + 3)
    s.mask(x - 3, y - 2, cover(d) * .8, "#FFFFFF")
    s.mask(x - 3, y - 3, cover(d), "#0B0D12")
    d = rounded(w, h, radius)
    m = cover(d)
    s.vgrad(x, y, w, h, [(0, "#0A2C86"), (4, "#1450C4"), (h * .45, "#1B62DC"), (h * .75, "#1558CE"), (h - 1, "#3E8CF2")], m)
    s.a[y:y + h:2, x:x + w] *= 1 - .07 * m[::2][..., None]
    yy, xx = np.mgrid[0:h, 0:w]
    s.mask(x, y, m * (yy < h * .40) * (.20 - .12 * yy / (h * .4)), "#DDF0FF")
    s.mask(x, y, small(blank(d), np.minimum(d, 1 - d))[1] * .6, "#03103A")


def disc_picture(turn, light=1.0):
    """Magneto-optical: colours fan out from the light and stay where they are, while the label turns with the disc."""
    s = Sheet(DISC, DISC)
    s.alpha = np.zeros((DISC, DISC))
    x, y = grid(DISC, DISC)
    c = DISC / 2
    dx, dy = x - c, y - c
    far, ang = np.hypot(dx, dy), np.degrees(np.arctan2(dy, dx))
    base = np.full((*far.shape, 3), 168.) * (1 + .06 * np.sin(far * 6))[..., None]
    for at, wide, power in ((-52, 26, 1.0), (128, 26, .8), (20, 14, .45), (200, 14, .45)):  # four fans of colour
        off = (ang - at + 180) % 360 - 180
        k = np.exp(-(off / wide) ** 2) * power
        hue = np.clip((off / wide + 1.3) / 2.6, 0, 1)[..., None]
        fan = np.stack([np.interp(hue[..., 0], [0, .2, .4, .6, .8, 1], v) for v in ([255, 255, 200, 90, 90, 210], [90, 210, 255, 240, 150, 90], [120, 90, 120, 255, 255, 255])], -1)
        base = base * (1 - k[..., None] * .8) + (fan * .55 + 118) * k[..., None] * .8
    dark = np.exp(-(((ang - 80 + 180) % 360 - 180) / 30) ** 2) + np.exp(-(((ang + 105 + 180) % 360 - 180) / 26) ** 2)
    base *= (1 - .38 * dark)[..., None]
    # the printed label: a blue sector with a white bar, it turns
    a = (ang - turn) % 360
    label = (far > 11.5) & (far < 19.5)
    base = np.where((label & (a < 215))[..., None], rgb("#1E58C8") * (.86 + .3 * np.exp(-(((ang + 52 + 180) % 360 - 180) / 40) ** 2))[..., None], base)
    base = np.where((label & (a > 8) & (a < 64) & (far > 14.5) & (far < 16.3))[..., None], rgb("#FFFFFF"), base)
    base = np.where((label & (a > 80) & (a < 100))[..., None], rgb("#FF7A1A"), base)
    base = np.where((np.abs(far - 11.4) < .5)[..., None] | (np.abs(far - 19.6) < .4)[..., None], base * .55, base)
    hub = lit(dome(9.5 - far, 3), "#C8CCD4", ambient=.45, diffuse=.7, gloss=.7, shine=16)
    base = np.where((far < 9.5)[..., None], hub, base)
    hole = (far < 3.2) | ((np.abs(((ang - turn) % 120) - 60) < 14) & (far > 5) & (far < 7.6))
    base = np.where(hole[..., None], rgb("#14161B"), base)
    s.put(0, 0, small(base * light, c - .5 - far))
    s.mask(0, 0, small(blank(far), np.minimum(c - .5 - far, far - c + 1.6))[1], "#3A3E48")
    # smoked glass lies over it
    yy, xx = np.mgrid[0:DISC, 0:DISC]
    m = s.alpha.copy()
    s.mask(0, 0, m * .16, "#0A1A40")
    s.mask(0, 0, m * (xx + yy * 1.6 < 58) * .16, "#FFFFFF")
    return s


def slot(s, x, y, w, h):
    d = rounded(w + 6, h + 6, 8)
    s.mask(x - 3, y - 2, cover(d) * .8, "#FFFFFF")
    s.mask(x - 3, y - 3, cover(d), "#0B0D12")
    d = rounded(w, h, 5)
    m = cover(d)
    s.vgrad(x, y, w, h, ["#05070B", "#151922", "#1C212C", "#10131A"], m)
    with part(s):
        p = disc_picture(20, .55)
        s.put(x + (w - DISC) // 2, y + (h - DISC) // 2, (p.a, p.alpha))
    yy, xx = np.mgrid[0:h, 0:w]
    s.mask(x, y, m * (xx + yy * 1.6 < 62) * .10, "#FFFFFF")


@thing
def chrome_round(s, r, icon, down, blue=False):
    x, y, w, h = r
    d = disc(w, h)
    s.mask(x, y + 1, cover(d) * .7, "#FFFFFF")
    s.mask(x, y, cover(d), INK)
    d = disc(w, h, 1)
    s.put(x, y, small(rows([(0, "#FFFFFF"), (h * .5, "#C4CAD3"), (h - 1, "#7C8390")], h, w), d))
    d = disc(w, h, 3)
    s.mask(x, y, cover(d), "#59606C")
    d = disc(w, h, 4)
    face = [(0, "#8A929F"), (h * .3, "#A8AFBA"), (h * .62, "#C2C8D1"), (h - 5, "#E4E8EC")] if down else [(4, "#FFFFFF"), (h * .30, "#EEF1F4"), (h * .49, "#D3D8DF"), (h * .5, "#A9B0BC"), (h * .7, "#BEC5CE"), (h - 6, "#F0F3F6")]
    if blue:
        face = [(0, "#0A3C9C"), (h * .4, "#1B60D0"), (h - 5, "#52A8FF")] if down else [(4, "#BCDCFF"), (h * .30, "#5E9FF2"), (h * .49, "#2F74DC"), (h * .5, "#0E48B0"), (h * .72, "#1E68D8"), (h - 6, "#7CC4FF")]
    s.put(x, y, small(rows(face, h, w), d))
    if not down:  # the ellipse of light
        gx, gy = grid(w, h)
        e = 1 - np.hypot((gx - w / 2) / (w * .32), (gy - h * .26) / (h * .15))
        s.mask(x, y, cover(e * 6) * np.linspace(.85, .1, h)[:, None], "#FFFFFF")
    k = 1 if down else 0
    art = ICONS[icon].strip("\n").split("\n")
    s.icon(x + (w - len(art[0])) // 2 + k, y + (h - len(art)) // 2 + k, ICONS[icon].replace(".", " "), "#FFFFFF" if blue else "#2A303B", shade="#0A2E7A" if blue else "#FFFFFF")


def pill(s, r, down=False):
    x, y, w, h = r
    q = h / 2
    d = rounded(w, h, q)
    s.mask(x, y + 1, cover(d)[:, :] * .7, "#FFFFFF")
    s.mask(x, y, cover(rounded(w, h, q)), INK)
    d = rounded(w, h, q, 1)
    s.put(x, y, small(rows([(0, "#8A929F"), (h * .4, "#A8AFBA"), (h - 1, "#D8DDE3")] if down else [(1, "#FFFFFF"), (h * .40, "#E6EAEE"), (h * .5, "#C4CAD3"), (h * .8, "#CFD5DC"), (h - 2, "#EEF1F4")], h, w), d))
    if not down:
        s.mask(x, y, small(blank(d), np.minimum(d, 1 - d))[1] * (np.arange(h)[:, None] < h / 2), "#FFFFFF")
    return 1 if down else 0


@thing
def text_button(s, name, label, down, led=None):
    x, y, w, h = r = rect(name)
    k = pill(s, r, down and led is None)
    if led is None:
        s.text(x + w // 2 + k, y + (h - 5) // 2 + k, label, "#2A303B", anchor="m", shade="#FFFFFF" if not down else None)
        return
    lx, ly = x + 6, y + h // 2 - 2
    s.fill(lx, ly, 5, 4, "#4A505C")
    s.fill(lx + 1, ly + 1, 3, 2, "#58B4FF" if led else "#1C2A48")
    if led:
        s.frame(lx - 1, ly - 1, 7, 6, "#8CC8FF")
    s.text(x + 12 + (w - 16) // 2, y + (h - 5) // 2, label, "#2A303B", anchor="m", shade="#FFFFFF")


@thing
def groove(s, r, filled, vertical=False, center=False):
    x, y, w, h = r
    if vertical:
        cx = x + w // 2
        for k in range(0, h - 10, 8):
            for q in (cx - 8, cx + 4):
                s.hline(q, y + 5 + k, 4, "#7C8390")
                s.hline(q, y + 6 + k, 4, "#FFFFFF")
        d = rounded(6, h, 3)
        s.mask(cx - 3 + 1, y + 1, cover(d), "#FFFFFF")
        s.mask(cx - 3, y, cover(d), INK)
        if filled:
            s.hgrad(cx - 2, y + 1, 4, h - 2, ["#1B60D0", "#7CC8FF", "#BCE4FF", "#1B60D0"])
        else:
            s.hgrad(cx - 2, y + 2, 4, h - 4, ["#0B0D12", "#1C212C", "#262C38", "#343B49"])
        return
    cy = y + h // 2
    d = rounded(w, 7, 4)
    s.mask(x, cy - 2, cover(d), "#FFFFFF")
    s.mask(x, cy - 3, cover(d), INK)
    s.vgrad(x + 1, cy - 2, w - 2, 5, ["#1B60D0", "#7CC8FF", "#BCE4FF", "#4C9CF0", "#1B60D0"] if filled else ["#0B0D12", "#161A22", "#1C212C", "#262C38", "#343B49"], cover(rounded(w - 2, 5, 3)))


def panel(down, bare=False):
    s = Sheet()
    s.bare = bare
    s.alpha = np.zeros((s.h, s.w))
    # ------------------------------------------------------------- player
    case(s, 0, LAYOUT["player"]["height"], 3)
    title(s, 0, "Faceplate", "DIGITAL AUDIO", down)
    with part(s):
        for n, art, dy in (("menu", "menu", 3), ("skins", "eject", 2)):
            x, y, w, h = r = rect(n)
            k = pill(s, r, down)
            s.icon(x + 8 + k, y + dy + k, ICONS[art].replace(".", " "), "#2A303B" if n == "menu" else "#1B60D0")
    slot(s, 9, 21, 66, 76)
    screen(s, 81, 21, 180, 76)
    with part(s):
        x, y, w, h = rect("clock")
        for k in range(4):
            s.mask(x + (0, 14, 33, 47)[k] + 7, y, digit("8"), "#134FB8")
        s.mask(x + 35, y, digit(":"), "#134FB8")
    s.hline(86, 73, 98, "#4E94F0")
    with part(s):
        x, y, w, h = rect("cover")
        s.frame(x - 1, y - 1, w + 2, h + 2, "#5E9FF2")
    groove(s, rect("seek"), down)
    groove(s, rect("volume"), down)
    groove(s, rect("balance"), down, center=True)
    text_button(s, "eqToggle", "EQ", down, led=down)
    text_button(s, "listToggle", "PL", down, led=down)
    for name in KEYS:
        chrome_round(s, rect(name), name, down, blue=name == "play")
    text_button(s, "shuffle", "SHUF", down, led=down)
    text_button(s, "repeat", "REP", down, led=down)
    # ------------------------------------------------------------- equalizer
    oy = ORIGIN["eq"]
    case(s, oy, LAYOUT["eq"]["height"], 8, top=3)
    title(s, oy, "Sound", "10 BANDS", down)
    text_button(s, "eqOn", "ON", down, led=down)
    text_button(s, "presets", "PRESETS", down)
    with part(s):
        x, y, w, h = rect("curve")
        screen(s, x + 2, y + 2, w - 4, h - 4, 3)
    names = ["preamp"] + [f"band{i}" for i in range(10)]
    for name in names:
        groove(s, rect(name), down, vertical=True)
    for label, name in zip(["PRE", "60", "170", "310", "600", "1K", "3K", "6K", "12K", "14K", "16K"], names):
        x, y, w, h = rect(name)
        s.text(x + w // 2, y + h + 3, label, "#3A414D", anchor="m", shade="#F4F6F9")
    # ------------------------------------------------------------- playlist
    oy, body, foot = ORIGIN["listTitle"], LAYOUT["list"]["body"], LAYOUT["list"]["footer"]
    case(s, oy, LAYOUT["list"]["title"] + body + foot, 13, top=3, bottom=10)
    title(s, oy, "Playlist", "MEMORY", down)
    y = ORIGIN["listBody"]
    s.a[y:y + body] = s.a[y + body // 2]
    s.alpha[y:y + body] = 1
    for x, c in ((5, "#0B0D12"), (6, "#0B0D12"), (7, "#03103A"), (262, "#03103A"), (263, "#0B0D12"), (264, "#0B0D12"), (265, "#FFFFFF")):
        s.vline(x, y, body, c)
    s.fill(8, y, 254, body, "#103C9E")
    s.fill(5, y, 260, 2, "#0B0D12"); s.fill(7, y + 2, 256, 1, "#03103A")
    f = ORIGIN["listFooter"]
    s.fill(5, f, 260, 2, "#0B0D12"); s.hline(5, f + 2, 261, "#FFFFFF")
    for name, label in (("library", "LIBRARY"), ("add", "ADD"), ("remove", "REMOVE"), ("save", "LISTS")):
        text_button(s, name, label, down)
    with part(s):
        x, y, w, h = rect("total")
        screen(s, x + 2, y + 2, w - 4, h - 4, 3)
    return s


SEGMENTS = {"0": "abcdef", "1": "bc", "2": "abged", "3": "abgcd", "4": "fgbc", "5": "afgcd", "6": "afgedc", "7": "abc", "8": "abcdefg", "9": "abcdfg", "-": "g", " ": ""}


def digit(ch):
    """Thin upright segments with cut corners, 12 x 23."""
    if ch == ":":
        m = np.zeros((23, 5), bool)
        m[7:9, 1:3] = m[15:17, 1:3] = True
        return m
    m = np.zeros((23, 12), bool)
    for name, y in (("a", 0), ("g", 10), ("d", 21)):
        if name in SEGMENTS[ch]:
            m[y, 2:10] = m[y + 1, 2:10] = True
    for name, x, y0, y1 in (("f", 0, 2, 10), ("b", 10, 2, 10), ("e", 0, 12, 21), ("c", 10, 12, 21)):
        if name in SEGMENTS[ch]:
            m[y0:y1, x:x + 2] = True
    return m


def glyph_strip(chars, width):
    im = np.zeros((23, sum(width(c) for c in chars), 4), np.uint8)
    x = 0
    for c in chars:
        g = digit(c)
        im[:, x:x + g.shape[1]][g] = [240, 250, 255, 255]
        x += width(c)
    return Image.fromarray(im, "RGBA")


def cap(s, x, y, w, h):
    """A chrome knob."""
    d = rounded(w, h, 4)
    s.mask(x, y, cover(d), INK)
    d = rounded(w, h, 4, 1)
    s.put(x, y, small(rows([(1, "#FFFFFF"), (h * .42, "#D9DEE4"), (h * .5, "#8C94A1"), (h * .75, "#B4BBC5"), (h - 2, "#F4F6F8")], h, w), d))


def window():
    s = Sheet(W, 64, STEEL)
    s.alpha = np.zeros((64, W))
    s.alpha[:34] = 1
    s.vgrad(0, 0, W, 18, [(0, INK), (1, "#FFFFFF"), (2, "#F1F3F6"), (7, "#D9DDE3"), (8, "#C0C6CF"), (13, "#D2D7DE"), (15, "#E4E8EC"), (16, "#8D93A0"), (17, INK)])
    b = np.zeros((16, W, 3)) + rgb("#CDD2D9") + ((noise(16, W, 9, 6, .12, .7) - .5) * 5)[..., None]
    s.a[18:34] = b
    for x, c in ((0, INK), (1, "#FFFFFF"), (W - 2, "#8D93A0"), (W - 1, INK)):
        s.vline(x, 18, 16, c)
    pill_radius = 7
    for x, down in ((0, False), (50, True)):
        d = rounded(48, 24, pill_radius)
        s.mask(x, 36, cover(d), INK)
        d = rounded(48, 24, pill_radius, 1)
        s.put(x, 36, small(rows([(0, "#8A929F"), (10, "#A8AFBA"), (23, "#D8DDE3")] if down else [(1, "#FFFFFF"), (10, "#E6EAEE"), (12, "#C4CAD3"), (19, "#CFD5DC"), (22, "#EEF1F4")], 24, 48), d))
    s.fill(100, 36, 48, 24, "#0B0D12")
    s.fill(101, 37, 46, 22, "#03103A")
    s.fill(102, 38, 45, 21, "#103C9E")
    for x, on in ((150, False), (164, True)):
        d = disc(12, 12)
        s.mask(x, 36, cover(d), INK)
        d = disc(12, 12, 1)
        s.put(x, 36, small(rows([(1, "#FFFFFF"), (11, "#7C8390")], 12, 12), d))
        d = disc(12, 12, 2.4)
        s.put(x, 36, small(gel(d, "#2E8CFF" if on else "#1C2A48", 3, glow=1.2 if on else .1, cap=.7), d))
    cap(s, 178, 36, 10, 24)
    for x, full in ((190, False), (230, True)):
        groove(s, (x, 36, 38, 9), full)
    return s


def strip():
    s = Sheet(W, STRIP, STEEL)
    s.alpha = np.zeros((STRIP, W))
    colors = {"text": "#D6EBFF", "dim": "#8FBAF0", "playing": "#FFFFFF", "selection": "#2E7CE8", "display": LCD, "accent": BLUE, "low": "#7CC8FF", "mid": "#BCE4FF", "high": "#FFFFFF"}
    w = LAYOUT["well"]
    for k, c in colors.items():
        s.fill(LAYOUT["wells"][k]["x"], w["y"], w["w"], w["h"], c)
    for name, k in LAYOUT["knobs"].items():
        x, y, kw, kh = k["x"], k["y"], k["w"], k["h"]
        cap(s, x, y, kw, kh)
        if name == "eq":
            s.hline(x + 3, y + kh // 2 - 1, kw - 6, "#1B60D0"); s.hline(x + 3, y + kh // 2, kw - 6, "#FFFFFF")
        else:
            s.vline(x + kw // 2 - 1, y + 4, kh - 8, "#1B60D0"); s.vline(x + kw // 2, y + 4, kh - 8, "#FFFFFF")
    return s


def film():
    f = Image.new("RGBA", (DISC, DISC * (TURNS + 2)))
    for k in range(TURNS):
        f.paste(disc_picture(20 + 360 * k / TURNS).image(None), (0, DISC * k))
    f.paste(disc_picture(20).image(None), (0, DISC * TURNS))
    f.paste(disc_picture(20, .55).image(None), (0, DISC * (TURNS + 1)))
    return f


if __name__ == "__main__":
    chars = "0123456789-: "
    width = lambda c: 5 if c == ":" else 14
    art = [panel(False).image(None), panel(True).image(None), strip().image(None), window().image(None), panel(False, True).image(None)]  # everybody had 24-bit colour by now
    if len(sys.argv) > 1:
        sheet(sys.argv[1], *art[:4])
    save("minidisc", *art[:3], {
        "format": 1, "name": "Minidisc", "author": "Faceplate", "license": "CC0-1.0",
        "fonts": {
            "display": {"file": "ostry-sans-11.ttf", "size": 11}, "small": {"file": "silkscreen.ttf", "size": 8}, "list": {"file": "ostry-sans-10.ttf", "size": 10},
            "clock": {"glyphs": "clock.png", "chars": chars, "widths": [width(c) for c in chars]},
        },
        "frames": {"state": {"file": "disc.png", "count": TURNS + 2}},
        "spectrum": ["#7CC8FF", "#BCE4FF", "#FFFFFF"], "curve": ["#FFFFFF"],
    }, {"clock.png": glyph_strip(chars, width), "window.png": art[3], "bare.png": art[4], "disc.png": film()})
