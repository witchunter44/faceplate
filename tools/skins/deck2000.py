# SPDX-License-Identifier: CC0-1.0
"""Deck 2000: the removable front of a car stereo. Dark brushed metal, one line of gold, a green display."""
import numpy as np
from PIL import Image
from pixels import *

INK, GOLD1, GOLD2, GOLD3 = "#0B0D14", "#FFEFA6", "#D4BD7B", "#8F7A3E"
LCD, LCD_OFF = "#00E000", "#0B2A0B"
MID = 254 // 2 + 8


def case(s, y, h, seed):
    """Brushed metal, brightest in the middle, with a lit upper and left edge."""
    s.hgrad(0, y, W, h, [(0, "#1D1F2D"), (30, "#26293A"), (W // 2, "#363B52"), (-31, "#26293A"), (-1, "#1A1C29")])
    s.add(0, y, (noise(h, W, seed, kx=.12, ky=5, beta=.7) - .5) * 15)
    s.vgrad(0, y, W, 5, ["#565C78", "#3A3F58", "#343A50", "#30354A", "#2C3146"])
    s.frame(0, y, W, h, INK)
    s.hline(1, y + 1, W - 2, "#6A7090")
    s.vline(1, y + 1, h - 2, "#4C526C")
    s.hline(1, y + h - 2, W - 2, "#12141D")
    s.vline(W - 2, y + 1, h - 2, "#12141D")


def title(s, y, name, lit, left=32, right=32):
    """Two pairs of gold lines run up to the name, as on a brass plate."""
    m = letters(name, "silkscreen", 8, 1)
    tw = m.shape[1]
    x = (W - tw) // 2
    for a, b in ((left, x - 5), (x + tw + 4, W - right)):
        for k in (0, 5):
            s.hline(a, y + 6 + k, b - a, GOLD1 if lit else GOLD2)
            s.hline(a, y + 7 + k, b - a, GOLD3)
            s.hline(a, y + 8 + k, b - a, "#0F111A")
    s.mask(x + 1, y + 8, m, INK)
    s.mask(x, y + 7, m, "#FFFFFF" if lit else "#E8EBF5")


def well(s, x, y, w, h, raster=True):
    """Sunken black glass."""
    s.frame(x - 1, y - 1, w + 2, h + 2, INK)
    s.hline(x - 1, y + h, w + 2, "#5B617A")
    s.vline(x + w, y - 1, h + 2, "#5B617A")
    s.fill(x, y, w, h, "#000000")
    if raster:
        s.a[y:y + h:2, x:x + w] = rgb("#071207")
        s.a[y:y + h, x:x + w:2] = rgb("#000000")
    s.hline(x, y, w, "#05070B")


FACE = [(0, "#EFFDFF"), (1, "#D4E5E9"), (2, "#C2D3DA"), (3, "#BCCDD5")]


def button(s, r, down=False, dark="#39455A"):
    x, y, w, h = r
    s.frame(x, y, w, h, INK)
    if down:
        s.vgrad(x + 1, y + 1, w - 2, h - 2, [(0, "#425061"), (1, "#74839A"), (3, "#8E9EB0"), (h * .6, "#A4B4C2"), (h - 4, "#B4C5CF"), (h - 3, "#C7D8E0")])
        s.vline(x + 1, y + 1, h - 2, "#56657A")
        s.vline(x + w - 2, y + 1, h - 2, "#C7D8E0")
    else:
        s.vgrad(x + 1, y + 1, w - 2, h - 2, FACE + [(h * .55, "#B7C8D1"), (h * .8, "#A4B4C2"), (h - 5, "#94A5B7"), (h - 4, "#758090"), (h - 3, "#425061")])
        s.vline(x + 1, y + 1, h - 3, "#EFFDFF")
        s.vline(x + w - 2, y + 2, h - 3, "#6C7A8C")
    return 1 if down else 0


@thing
def icon_button(s, name, icon, down, lit=None):
    x, y, w, h = r = rect(name)
    d = button(s, r, down)
    rows = ICONS[icon].strip("\n").split("\n")
    s.icon(x + (w - len(rows[0])) // 2 + d, y + (h - len(rows)) // 2 + d, ICONS[icon].replace(".", " "), lit or "#2B3547", None if down else "#E6F3F8")


@thing
def text_button(s, name, label, down, led=None):
    """led: None for a plain button, otherwise whether its little lamp is lit."""
    x, y, w, h = r = rect(name)
    d = button(s, r, down and led is None)
    if led is None:
        s.text(x + w // 2 + d, y + (h - 5) // 2 + d, label, "#26303F", anchor="m", shade=None if down else "#DCEBF1")
        return
    lx, ly = x + 5, y + (h - 6) // 2
    s.fill(lx, ly, 6, 6, INK)
    s.bevel(lx, ly, 6, 6, "#55647A", "#EFFDFF")
    s.fill(lx + 1, ly + 1, 4, 4, LCD if led else "#17301A")
    s.fill(lx + 1, ly + 1, 2, 1, "#CFFFCF" if led else "#2C5230")
    s.text(lx + 8 + (w - 15) // 2, y + (h - 5) // 2, label, "#26303F", anchor="m", shade="#DCEBF1")


@thing
def groove(s, r, filled, vertical=False, center=False):
    """The slot a slider runs in. filled: the lit version, shown up to the knob."""
    x, y, w, h = r
    if vertical:
        cx = x + w // 2
        for k in range(0, h - 10, 8):
            s.hline(cx - 7, y + 5 + k, 3, "#5B617A")
            s.hline(cx + 4, y + 5 + k, 3, "#5B617A")
        s.fill(cx - 3, y + 1, 6, h - 2, INK)
        s.bevel(cx - 3, y + 1, 6, h - 2, INK, "#5B617A")
        s.fill(cx - 2, y + 2, 4, h - 4, "#1A1C2A")
        if filled:
            s.vgrad(cx - 1, y + 2, 2, h - 4, ["#EF3110", "#D6B521", "#29CE10", "#188400"])
        else:
            s.fill(cx - 1, y + 2, 2, h - 4, "#000000")
        return
    cy = y + h // 2
    s.fill(x, cy - 3, w, 7, INK)
    s.hline(x, cy + 3, w, "#5B617A")
    s.vline(x + w - 1, cy - 3, 7, "#5B617A")
    if filled:
        colors = ["#188400", "#29CE10", "#8FDC20", "#D6B521", "#D66600"] if not center else ["#29CE10", "#29CE10"]
        s.hgrad(x + 1, cy - 2, w - 2, 5, colors)
        s.hline(x + 1, cy - 2, w - 2, "#0D4A05")
        s.a[cy - 2:cy + 3, x + 3:x + w - 1:4] *= .35
    else:
        s.vgrad(x + 1, cy - 2, w - 2, 5, ["#07080D", "#14161F", "#1B1E2B", "#1B1E2B", "#262A3B"])


def panel(down, bare=False):
    s = Sheet()
    s.bare = bare
    # ------------------------------------------------------------- player
    case(s, 0, LAYOUT["player"]["height"], 3)
    title(s, 0, "FACEPLATE", down)
    with part(s):
        x, y, w, h = r = rect("menu")
        d = button(s, r, down)
        s.icon(x + 8 + d, y + 4 + d, ICONS["menu"].replace(".", " "), "#2B3547")
    with part(s):
        x, y, w, h = r = rect("skins")
        d = button(s, r, down)
        s.icon(x + 8 + d, y + 3 + d, ICONS["eject"].replace(".", " "), "#8A5A10" if not down else "#5A3A08")
    well(s, 8, 22, 254, 62)
    # what a real display shows when it is off: the segments that are not lit
    with part(s):
        ghost = clock_glyph("8")
        cx, cy, _, _ = rect("clock")
        for k, gx in enumerate((8, 22, 41, 55)):
            s.mask(cx + gx + 1, cy, ghost, LCD_OFF)
        s.mask(cx + 36, cy, clock_glyph(":"), LCD_OFF)
    s.vline(103, 26, 54, "#123512")
    s.hline(106, 64, 152, "#123512")
    with part(s):
        x, y, w, h = rect("cover")
        s.frame(x - 1, y - 1, w + 2, h + 2, "#123512")
        for k in range(-h, w, 4):  # hatching where the cover will be
            for j in range(h):
                if 0 <= k + j < w:
                    s.a[y + j, x + k + j] = rgb("#0A1F0A")
    groove(s, rect("volume"), down)
    groove(s, rect("balance"), down, center=True)
    with part(s):
        bx, by, bw, bh = rect("balance")
        s.vline(bx + bw // 2, by + 1, 3, GOLD2)
    text_button(s, "eqToggle", "EQ", down, led=down)
    text_button(s, "listToggle", "PL", down, led=down)
    groove(s, rect("seek"), down)
    for name in ("previous", "play", "pause", "stop", "next"):
        icon_button(s, name, name, down)
    text_button(s, "shuffle", "SHUFFLE", down, led=down)
    text_button(s, "repeat", "REPEAT", down, led=down)
    # ------------------------------------------------------------- equalizer
    oy = ORIGIN["eq"]
    case(s, oy, LAYOUT["eq"]["height"], 5)
    title(s, oy, "EQUALIZER", down, 8, 8)
    text_button(s, "eqOn", "ON", down, led=down)
    text_button(s, "presets", "PRESETS", down)
    with part(s):
        x, y, w, h = rect("curve")
        well(s, x, y, w, h)
        s.hline(x, y + h // 2, w, "#123512")
    for name in ["preamp"] + [f"band{i}" for i in range(10)]:
        groove(s, rect(name), down, vertical=True)
    for label, name in zip(["PRE", "60", "170", "310", "600", "1K", "3K", "6K", "12K", "14K", "16K"], ["preamp"] + [f"band{i}" for i in range(10)]):
        x, y, w, h = rect(name)
        s.text(x + w // 2, y + h + 2, label, "#C9CFE0", anchor="m")
    # the scale between the preamp and the bands
    px, py, pw, ph = rect("preamp")
    for t, k in (("+12", 0), ("0", 28), ("-12", 56)):
        m = letters(t)
        s.mask(px + pw + 1 + (13 - m.shape[1]) // 2, py + 3 + k, m, "#8D95B4")
    # ------------------------------------------------------------- playlist
    oy, body, foot = ORIGIN["listTitle"], LAYOUT["list"]["body"], LAYOUT["list"]["footer"]
    case(s, oy, LAYOUT["list"]["title"] + body + foot, 9)
    title(s, oy, "PLAYLIST", down, 8, 8)
    y = ORIGIN["listBody"]
    # every row of the body is the same, because this part grows with the screen
    s.a[y:y + body] = s.a[y + body // 2]
    s.fill(7, y, 256, body, INK)
    s.vline(262, y, body, "#5B617A")
    s.fill(8, y, 254, body, "#000000")
    s.hline(7, ORIGIN["listFooter"], 256, "#5B617A")
    for name, label in (("library", "LIBRARY"), ("add", "ADD"), ("remove", "REMOVE"), ("save", "LISTS")):
        text_button(s, name, label, down)
    with part(s):
        x, y, w, h = rect("total")
        well(s, x, y, w, h)
    return s


SEGMENTS = {"0": "abcdef", "1": "bc", "2": "abged", "3": "abgcd", "4": "fgbc", "5": "afgcd", "6": "afgedc", "7": "abc", "8": "abcdefg", "9": "abcdfg", "-": "g", " ": ""}


def clock_glyph(ch):
    """Seven segment digits, 13 x 23, leaning slightly like on hi-fi gear."""
    if ch == ":":
        m = np.zeros((23, 5), bool)
        m[6:9, 2:5] = m[14:17, 1:4] = True
        return m
    m = np.zeros((23, 13), bool)
    on = SEGMENTS[ch]
    def bar(y, x0, x1):
        for k in range(3):
            inset = abs(k - 1)
            m[y + k, x0 + inset:x1 - inset] = True
    def post(x, y0, y1):
        for k in range(3):
            inset = abs(k - 1)
            m[y0 + inset:y1 - inset, x + k] = True
    if "a" in on: bar(0, 3, 12)
    if "g" in on: bar(10, 2, 11)
    if "d" in on: bar(20, 1, 10)
    if "f" in on: post(1, 2, 11)
    if "b" in on: post(10, 2, 11)
    if "e" in on: post(0, 12, 21)
    if "c" in on: post(9, 12, 21)
    return m


def glyph_strip(chars, width):
    cells = [clock_glyph(c) for c in chars]
    im = np.zeros((23, sum(width(c) for c in chars), 4), np.uint8)
    x = 0
    for c, g in zip(chars, cells):
        im[:, x:x + g.shape[1]][g] = [0, 224, 0, 255]
        im[0:1, x:x + g.shape[1]][g[0:1]] = [120, 255, 120, 255]
        x += width(c)
    return Image.fromarray(im, "RGBA")


def window():
    """The pieces that all other windows are built from; SkinMaker.kt says where each one lies."""
    s = Sheet(W, 64, "#26293A")
    case(s, 0, 64, 7)
    s.vgrad(1, 1, W - 2, 16, ["#6A7090", "#4A5070", "#3E4460", "#383E58", "#343950", "#2E3348", "#262A3C"])
    s.hline(0, 0, W, INK)
    s.hline(1, 14, W - 2, GOLD1)
    s.hline(1, 15, W - 2, GOLD3)
    s.hline(1, 16, W - 2, "#12141D")
    s.hline(0, 17, W, INK)
    body = Sheet(W, 48)
    case(body, 0, 48, 11)
    s.a[18:34] = body.a[16:32]
    s.fill(0, 34, W, 30, "#26293A")
    button(s, (0, 36, 48, 24))
    button(s, (50, 36, 48, 24), True)
    s.frame(100, 36, 48, 24, INK)
    s.hline(100, 59, 48, "#5B617A")
    s.vline(147, 36, 24, "#5B617A")
    s.fill(101, 37, 46, 22, "#000000")
    for x, on in ((150, False), (164, True)):
        s.fill(x, 36, 12, 12, INK)
        s.bevel(x, 36, 12, 12, "#12141D", "#6A7090")
        s.fill(x + 2, 38, 8, 8, LCD if on else "#17301A")
        s.fill(x + 3, 39, 3, 2, "#CFFFCF" if on else "#2C5230")
    button(s, (178, 36, 10, 24))
    for x, full in ((190, False), (230, True)):
        s.fill(x, 36, 38, 9, INK)
        s.hline(x, 44, 38, "#5B617A")
        s.vline(x + 37, 36, 9, "#5B617A")
        s.vgrad(x + 1, 37, 36, 7, ["#0D4A05", "#29CE10", "#29CE10", "#188400"] if full else ["#07080D", "#14161F", "#1B1E2B", "#262A3B"])
    return s


def strip():
    s = Sheet(W, STRIP, "#26293A")
    colors = {"text": LCD, "dim": "#00A000", "playing": "#FFFFFF", "selection": "#0000C6", "display": LCD, "accent": LCD, "low": "#188400", "mid": "#D6B521", "high": "#EF3110"}
    w = LAYOUT["well"]
    for k, c in colors.items():
        s.fill(LAYOUT["wells"][k]["x"], w["y"], w["w"], w["h"], c)
    for name, k in LAYOUT["knobs"].items():
        x, y, kw, kh = k["x"], k["y"], k["w"], k["h"]
        s.frame(x, y, kw, kh, INK)
        s.vgrad(x + 1, y + 1, kw - 2, kh - 2, [(0, "#FFFBE0"), (1, GOLD1), (2, "#E8D28E"), (kh * .5, GOLD2), (kh * .7, "#B9A364"), (kh - 4, GOLD3), (kh - 3, "#5C4C1E")])
        s.vline(x + 1, y + 1, kh - 3, GOLD1)
        s.vline(x + kw - 2, y + 2, kh - 3, "#6E5A22")
        if name == "eq":
            s.hline(x + 3, y + kh // 2 - 1, kw - 6, "#6E5A22")
            s.hline(x + 3, y + kh // 2, kw - 6, "#FFFBE0")
        else:
            for k in ((-4, 0, 4) if name == "seek" else (0,)):
                s.vline(x + kw // 2 - 1 + k, y + 4, kh - 8, "#6E5A22")
                s.vline(x + kw // 2 + k, y + 4, kh - 8, "#FFFBE0")
    return s


if __name__ == "__main__":
    chars = "0123456789-: "
    width = lambda c: 5 if c == ":" else 14
    save("deck2000", panel(False).image(), panel(True).image(), strip().image(), {
        "format": 1, "name": "Deck 2000", "author": "Faceplate", "license": "CC0-1.0",
        "fonts": {
            "display": {"file": "silkscreen.ttf", "size": 8}, "small": {"file": "silkscreen.ttf", "size": 8}, "list": {"file": "ostry-waski-11.ttf", "size": 11},
            "clock": {"glyphs": "clock.png", "chars": chars, "widths": [width(c) for c in chars]},
        },
        "spectrum": ["#%02X%02X%02X" % tuple(int(v) for v in c) for c in ramp(["#188400", "#29CE10", "#8FDC20", "#D6B521", "#D66600", "#EF3110"], 16)],
    }, {"clock.png": glyph_strip(chars, width), "window.png": window().image(), "bare.png": panel(False, True).image()})
    prev = Image.new("RGB", (W * 2 + 10, H + 64), "#3A6EA5")
    prev.paste(panel(False).image(), (0, 0)); prev.paste(panel(True).image(), (W + 10, 0)); prev.paste(strip().image(), (0, H)); prev.paste(window().image(), (W + 10, H))
    import sys
    if len(sys.argv) > 1: prev.resize((prev.width * 3, prev.height * 3), 0).save(sys.argv[1])
