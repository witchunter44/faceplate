# SPDX-License-Identifier: GPL-3.0-or-later
"""A tiny paint program for skins: everything is placed on whole pixels, light always comes from the top left."""
import contextlib, copy, functools, json, pathlib, re
import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = pathlib.Path(__file__).resolve().parents[2]
LAYOUT = json.loads((ROOT / "skin/assets/layout.json").read_text("utf-8"))
PATCH = {}
ORIGIN = {"player": 0}
W, STRIP, H = LAYOUT["width"], LAYOUT["strip"], 0


def arrange(**patch):
    """Changes the layout for this skin: arrange(player={"height": 180}, elements={"play": {"x": 3}})."""
    def merge(to, by):
        for k, v in by.items():
            if isinstance(v, dict) and isinstance(to.get(k), dict):
                merge(to[k], v)
            else:
                to[k] = v
    global H
    merge(LAYOUT, patch)
    merge(PATCH, json.loads(json.dumps(patch)))
    ORIGIN["eq"] = LAYOUT["player"]["height"]
    ORIGIN["listTitle"] = ORIGIN["eq"] + LAYOUT["eq"]["height"]
    ORIGIN["listBody"] = ORIGIN["listTitle"] + LAYOUT["list"]["title"]
    ORIGIN["listFooter"] = ORIGIN["listBody"] + LAYOUT["list"]["body"]
    H = ORIGIN["listFooter"] + LAYOUT["list"]["footer"]
    return H


arrange()
BAYER = np.array([[0, 32, 8, 40, 2, 34, 10, 42], [48, 16, 56, 24, 50, 18, 58, 26], [12, 44, 4, 36, 14, 46, 6, 38], [60, 28, 52, 20, 62, 30, 54, 22],
                  [3, 35, 11, 43, 1, 33, 9, 41], [51, 19, 59, 27, 49, 17, 57, 25], [15, 47, 7, 39, 13, 45, 5, 37], [63, 31, 55, 23, 61, 29, 53, 21]]) / 64 - 63 / 128


def rgb(c):
    return np.array([int(c.lstrip("#")[i:i + 2], 16) for i in (0, 2, 4)], float) if isinstance(c, str) else np.array(c, float)


def flat(c):
    """The nearest colour that a 16-bit screen can show without a pattern; for surfaces that are stretched."""
    v = rgb(c)
    return np.array([np.round(v[k] / 255 * n) * 255 / n for k, n in enumerate((31, 63, 31))])


def rect(name):
    """Absolute x, y, w, h of an element on the sheet."""
    e = LAYOUT["elements"][name]
    return e["x"], e["y"] + ORIGIN[e["in"]], e["w"], e["h"]


def noise(h, w, seed, kx=1.0, ky=1.0, beta=1.0):
    """1/f noise in 0..1; kx, ky stretch it (brushed metal, wood)."""
    r = np.random.default_rng(seed)
    fx, fy = np.fft.fftfreq(w)[None, :] * w * kx, np.fft.fftfreq(h)[:, None] * h * ky
    d = np.sqrt(fx ** 2 + fy ** 2)
    d[0, 0] = 1
    s = np.fft.ifft2(np.fft.fft2(r.standard_normal((h, w))) / d ** beta).real
    lo, hi = np.percentile(s, [0.5, 99.5])
    return np.clip((s - lo) / (hi - lo), 0, 1)


def ramp(stops, n):
    """Colours along n pixels. stops: colour, or (position in pixels, colour); negative positions count from the end."""
    pts = []
    for i, s in enumerate(stops):
        at, c = s if isinstance(s, tuple) else (i * (n - 1) / max(1, len(stops) - 1), s)
        pts.append((at + n if at < 0 else at, rgb(c)))
    pts.sort(key=lambda p: p[0])
    xs, cs = np.array([p[0] for p in pts]), np.array([p[1] for p in pts])
    return np.stack([np.interp(np.arange(n), xs, cs[:, k]) for k in range(3)], 1)


@contextlib.contextmanager
def part(s):
    """What is painted inside belongs to things that can be moved. On a bare panel it leaves no trace."""
    before = {k: copy.deepcopy(v) for k, v in vars(s).items() if k != "r"} if s.bare else None
    yield
    if before is not None:
        vars(s).update(before)


def thing(f):
    """A function that paints one movable thing."""
    @functools.wraps(f)
    def g(s, *a, **k):
        with part(s):
            return f(s, *a, **k)
    return g


class Sheet:
    bare = False

    def __init__(self, w=W, h=None, color="#000000"):
        h = h or H
        self.w, self.h = w, h
        self.a = np.zeros((h, w, 3)) + rgb(color)
        self.alpha = None  # 0..1 for every pixel, when the case has a shape of its own

    def fill(self, x, y, w, h, c):
        self.a[y:y + h, x:x + w] = rgb(c)
        if self.alpha is not None:
            self.alpha[y:y + h, x:x + w] = 1

    def paste(self, x, y, block, mask=None):
        h, w = block.shape[:2]
        l, u, r, b = max(0, -x), max(0, -y), min(w, self.w - x), min(h, self.h - y)
        if r <= l or b <= u:
            return
        block, mask = block[u:b, l:r], None if mask is None else mask[u:b, l:r]
        x, y, w, h = x + l, y + u, r - l, b - u
        t = self.a[y:y + h, x:x + w]
        m = 1.0 if mask is None else mask[..., None]
        if self.alpha is not None:
            under = self.alpha[y:y + h, x:x + w]
            # over nothing the piece keeps its own colour up to the last pixel
            t[:] = np.where((under < .01)[..., None], block, t)
            self.alpha[y:y + h, x:x + w] = 1 if mask is None else np.maximum(under, mask)
        t[:] = t * (1 - m) + block * m

    def vgrad(self, x, y, w, h, stops, mask=None):
        self.paste(x, y, np.repeat(ramp(stops, h)[:, None], w, 1), mask)

    def hgrad(self, x, y, w, h, stops, mask=None):
        self.paste(x, y, np.repeat(ramp(stops, w)[None], h, 0), mask)

    def add(self, x, y, block):
        h, w = block.shape[:2]
        self.a[y:y + h, x:x + w] += block if block.ndim == 3 else block[..., None]

    def hline(self, x, y, w, c):
        self.fill(x, y, w, 1, c)

    def vline(self, x, y, h, c):
        self.fill(x, y, 1, h, c)

    def bevel(self, x, y, w, h, light, dark):
        self.hline(x, y, w, light)
        self.vline(x, y, h, light)
        self.hline(x, y + h - 1, w, dark)
        self.vline(x + w - 1, y, h, dark)

    def frame(self, x, y, w, h, c):
        self.bevel(x, y, w, h, c, c)

    def mask(self, x, y, m, c):
        """Paints colour c through a 0..1 or boolean mask."""
        m = np.asarray(m, float)
        self.paste(x, y, np.zeros((*m.shape, 3)) + rgb(c), m)

    def icon(self, x, y, art, c, shade=None):
        """art: rows of text, '#' is a pixel. shade: colour of a copy one pixel to the right and down."""
        rows = [r for r in art.strip("\n").split("\n")]
        n = max(map(len, rows))
        m = np.array([[ch == "#" for ch in r.ljust(n)] for r in rows])
        if shade is not None:
            self.mask(x + 1, y + 1, m, shade)
        self.mask(x, y, m, c)

    def text(self, x, y, s, c, font="silkscreen", size=8, anchor="l", shade=None, spacing=0):
        """One-bit text; y is the top of the capitals."""
        m = letters(s, font, size, spacing)
        if anchor == "m":
            x -= m.shape[1] // 2
        elif anchor == "r":
            x -= m.shape[1]
        if shade is not None:
            self.mask(x + 1, y + 1, m, shade)
        self.mask(x, y, m, c)
        return m.shape[1]

    def put(self, x, y, piece, shade=1.0):
        """A piece from relief.py: a picture and how much of every pixel it covers."""
        p, m = piece
        self.paste(x, y, p * shade, m)

    def image(self, bits=(5, 6, 5), dither=1.0):
        """Reduced to 16-bit colour with an ordered pattern, the way a skin looked on a screen of its time."""
        a = np.clip(self.a, 0, 255)
        if bits:
            grid = np.tile(BAYER, (self.h // 8 + 1, self.w // 8 + 1))[:self.h, :self.w]
            for k, b in enumerate(bits):
                n = 2 ** b - 1
                a[..., k] = np.clip(np.round(a[..., k] / 255 * n + grid * dither), 0, n) * 255 / n
        im = Image.fromarray(np.round(a).astype(np.uint8), "RGB")
        if self.alpha is not None:
            im.putalpha(Image.fromarray(np.round(np.clip(self.alpha, 0, 1) * 255).astype(np.uint8), "L"))
        return im


_fonts, _caps = {}, {}


def letters(s, font="silkscreen", size=8, spacing=0):
    f = _fonts.setdefault((font, size), ImageFont.truetype(str(ROOT / f"skin/assets/fonts/{font}.ttf"), size))
    widths = [int(round(f.getlength(ch))) + spacing for ch in s]
    im = Image.new("1", (max(1, sum(widths) - spacing), size + size // 3 + 1))
    d = ImageDraw.Draw(im)
    d.fontmode = "1"
    x = 0
    for ch, w in zip(s, widths):
        d.text((x, 0), ch, 1, font=f)
        x += w
    m = np.array(im)
    cap = _caps.get((font, size))
    if cap is None:  # rows between the top of the font and the top of its capitals are left out
        t = Image.new("1", (size * 2, size * 2))
        g = ImageDraw.Draw(t)
        g.fontmode = "1"
        g.text((0, 0), "H", 1, font=f)
        cap = _caps[(font, size)] = int(np.where(np.array(t).any(1))[0][0])
    rows = np.where(m.any(1))[0]
    return m if len(rows) == 0 else m[cap:rows[-1] + 1]


ICONS = {
    "previous": """
##.......#
##.....###
##...#####
##.#######
##########
##.#######
##...#####
##.....###
##.......#
""",
    "play": """
#........
###......
#####....
#######..
#########
#######..
#####....
###......
#........
""",
    "pause": """
###...###
###...###
###...###
###...###
###...###
###...###
###...###
###...###
###...###
""",
    "stop": """
#########
#########
#########
#########
#########
#########
#########
#########
#########
""",
    "next": """
#.......##
###.....##
#####...##
#######.##
##########
#######.##
#####...##
###.....##
#.......##
""",
    "eject": """
...##...
..####..
.######.
########
........
########
""",
    "menu": """
########
........
########
........
########
""",
}


def shapes(boxes=None):
    """The colour map that touch follows. boxes: name -> mask of its rectangle, for things that are not rectangles."""
    order = re.search(r"val order\b.*?\(([^)]*)\)", (ROOT / "app/src/main/java/app/faceplate/player/skin/MapColors.kt").read_text("utf-8"), re.S)[1]
    order = re.findall(r'"(\w+)"', order)
    steps = (0, 85, 170, 255)
    colors = [(r, g, b) for r in steps for g in steps for b in steps if not (r == g == b)]
    im = np.full((H, W, 3), 255, np.uint8)
    items = sorted((k for k, e in LAYOUT["elements"].items() if not e.get("hidden")), key=lambda k: LAYOUT["elements"][k]["kind"] != "roll")
    for k in items:
        x, y, w, h = rect(k)
        m = np.ones((h, w), bool) if not boxes or k not in boxes else boxes[k]
        im[y:y + h, x:x + w][m] = colors[order.index(k) * 23 % len(colors)]
    return Image.fromarray(im, "RGB")


def sheet(folder, panel, pressed, strip, window, scale=3):
    """Everything side by side, to look at while drawing."""
    d = panel.width // W
    prev = Image.new("RGB", (panel.width * 2 + 10, panel.height + 64 * d), "#3A6EA5")
    for im, at in ((panel, (0, 0)), (pressed, (panel.width + 10, 0)), (strip, (0, panel.height)), (window.resize((window.width * d, window.height * d), 0), (panel.width + 10, panel.height))):
        prev.paste(im, at, im if im.mode == "RGBA" else None)
    prev.resize((prev.width * scale // d, prev.height * scale // d), 0).save(folder)


def save(folder, panel, pressed, strip, info, extra=None):
    if PATCH:
        info = {**info, "layout": PATCH}
    out = ROOT / "skin/assets/skins" / folder
    out.mkdir(parents=True, exist_ok=True)
    panel.save(out / "panel.png", optimize=True)
    pressed.save(out / "pressed.png", optimize=True)
    strip.save(out / "strip.png", optimize=True)
    for name, im in (extra or {}).items():
        im.save(out / name, optimize=True)
    (out / "skin.json").write_text(json.dumps(info, indent=2, ensure_ascii=False) + "\n", "utf-8", newline="\n")
    print(folder, *(f"{p.name} {p.stat().st_size // 1024} KB" for p in sorted(out.iterdir())))
