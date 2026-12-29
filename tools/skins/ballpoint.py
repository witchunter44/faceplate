# SPDX-License-Identifier: CC0-1.0
"""Ballpoint: drawn with a pen on squared paper during a boring lesson, then scanned. This is what the paper template is for."""
import sys
import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont
import pixels
from pixels import *

D, SS = 4, 2  # four scanned pixels to a unit; the pen is drawn twice as fine and averaged
K = D * SS
PAPER, GRID, PEN, RED, HIGH = "#FBFAF3", "#BFD6EA", "#1B2FA8", "#C4202C", "#FFF176"
FONT = ROOT / "skin/assets/fonts/ballpoint.ttf"
H = arrange(eq={"height": 128}, player={"height": 176}, elements={"curve": {"pad": 2}, "total": {"pad": 2}})


class Page:
    """Paper with ink on it, measured in units."""
    bare = False

    def __init__(self, w=W, h=None, paper=True, seed=1):
        self.w, self.h = w, h or pixels.H
        self.r = np.random.default_rng(seed)
        self.a = np.zeros((self.h * D, self.w * D, 3)) + rgb(PAPER)
        self.alpha = np.ones((self.h * D, self.w * D)) if paper else np.zeros((self.h * D, self.w * D))
        self.ink = {}
        self.layer(HIGH)  # the marker lies under everything else
        if paper:
            self.squares(0, self.h)

    def squares(self, y0, y1, phase=0):
        """5 mm squares, printed in pale blue."""
        t = self.a[y0 * D:y1 * D]
        for k in range(phase * D, t.shape[0], 8 * D):
            t[k:k + 1] = rgb(GRID)
        t[:, 3 * D::8 * D] = rgb(GRID)

    def layer(self, c):
        return self.ink.setdefault(c, np.zeros((self.h * K, self.w * K), np.uint8))

    def pen(self, points, c=PEN, width=.95, wobble=.28, over=.5):
        """One stroke of the hand through the points."""
        p = np.array(points, float)
        if over:  # the hand never stops exactly at the corner
            for i, j in ((0, 1), (-1, -2)):
                v = p[i] - p[j]
                p[i] = p[i] + v / max(1e-6, np.hypot(*v)) * self.r.uniform(-.2, over)
        out = [p[:1]]
        for a, b in zip(p[:-1], p[1:]):
            n = max(2, int(np.hypot(*(b - a)) / 1.2))
            out.append(a + (b - a) * np.linspace(0, 1, n + 1)[1:, None])
        p = np.vstack(out)
        n = len(p)
        drift = np.cumsum(self.r.normal(0, 1, (n, 2)), 0)
        drift -= np.linspace(0, 1, n)[:, None] * drift[-1]
        drift *= wobble / max(1.0, np.abs(drift).max())
        p = p + drift
        q = np.round(p * K * 16).astype(np.int32)
        im = self.layer(c)
        press = width * (1 + .16 * np.sin(np.linspace(0, 3.1, n)) + self.r.normal(0, .05, n))
        for i in range(n - 1):
            cv2.line(im, tuple(map(int, q[i])), tuple(map(int, q[i + 1])), 255, max(1, int(round(press[i] * K))), cv2.LINE_AA, 4)

    def box(self, x, y, w, h, c=PEN, twice=False, width=.95, r=0):
        for n in range(2 if twice else 1):
            j = lambda: self.r.uniform(-.45, .45) * n
            self.pen([(x + j(), y + j()), (x + w + j(), y + j())], c, width)
            self.pen([(x + w + j(), y + j()), (x + w + j(), y + h + j())], c, width)
            self.pen([(x + w + j(), y + h + j()), (x + j(), y + h + j())], c, width)
            self.pen([(x + j(), y + h + j()), (x + j(), y + j())], c, width)

    def round(self, cx, cy, rx, ry, c=PEN, turns=1.12, width=.95):
        t = np.linspace(0, 1, 60)
        a = -2 + t * turns * 2 * np.pi
        k = 1 + .035 * np.sin(a * 1.5 + 1) + (t - .5) * .05
        self.pen(np.stack([cx + np.cos(a) * rx * k, cy + np.sin(a) * ry * k], 1), c, width, .15, 0)

    def hatch(self, inside, x, y, w, h, c=PEN, gap=2.0, width=.75, up=True):
        """Quick slanting strokes that follow a shape. inside(x, y) says where."""
        n = int((w + h) / gap) + 1
        for i in range(n):
            t = np.linspace(0, 1, int(max(w, h)) * 2 + 2)
            s = i * gap + self.r.uniform(-.25, .25)
            px = x + s - (1 - t) * h
            py = (y + (1 - t) * h) if not up else y + h - t * h
            px = x + s - h + (t * h if up else (1 - t) * h)
            m = inside(px, py)
            if m.sum() > 1:
                k = np.where(m)[0]
                self.pen([(px[k[0]], py[k[0]]), (px[k[-1]], py[k[-1]])], c, width, .2, .4)

    def fill(self, points, c=PEN, gap=1.15):
        """A shape coloured in."""
        q = np.array(points, np.float32)
        lo, hi = q.min(0), q.max(0)
        inside = lambda a, b: np.array([cv2.pointPolygonTest(q, (float(u), float(v)), True) > .1 for u, v in zip(a, b)])
        self.hatch(inside, lo[0], lo[1], hi[0] - lo[0], hi[1] - lo[1], c, gap, 1.0)
        self.pen(list(points) + [points[0]], c, 1.0, .2)

    def text(self, x, y, s, c=PEN, size=11, anchor="l", bold=0):
        """y is the top of the capitals."""
        f = ImageFont.truetype(str(FONT), int(size * K))
        w = f.getlength(s) / K
        x = x - w / 2 if anchor == "m" else x - w if anchor == "r" else x
        im = Image.new("L", (self.w * K, int(size * 1.6 * K)))
        d = ImageDraw.Draw(im)
        cap = f.getbbox("H")[1]
        d.text((x * K, int(size * .3 * K) - cap), s, 255, font=f)
        m = np.array(im)
        if bold:
            m = cv2.dilate(m, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (int(bold * K) | 1,) * 2))
        t = int((y - size * .3) * K)
        l = self.layer(c)
        a, b = max(0, t), min(l.shape[0], t + m.shape[0])
        l[a:b] = np.maximum(l[a:b], m[a - t:b - t])
        return w

    def bubble(self, y, s, size=15):
        """Fat letters with an outline and a shadow, the kind every exercise book is full of."""
        f = ImageFont.truetype(str(FONT), int(size * K))
        w = sum(f.getlength(ch) / K + 2.1 for ch in s)
        x = (self.w - w) / 2
        body = np.zeros((int(26 * K), self.w * K), np.uint8)
        for i, ch in enumerate(s):
            im = Image.new("L", body.shape[::-1])
            ImageDraw.Draw(im).text((x * K, (4.2 + (.5 if i % 2 else -.4)) * K - f.getbbox("H")[1]), ch, 255, font=f)
            body = np.maximum(body, np.array(im))
            x += f.getlength(ch) / K + 2.1
        e = lambda r: cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (int(r * K) | 1,) * 2)
        fat = cv2.dilate(body, e(2.0))
        out = cv2.dilate(fat, e(1.7))
        shade = np.zeros_like(out)
        for k in range(1, int(1.9 * K)):
            shade[k:, k:] = np.maximum(shade[k:, k:], out[:-k, :-k])
        yy, xx = np.mgrid[0:out.shape[0], 0:out.shape[1]]
        lines = ((xx + yy) % int(1.7 * K) < .85 * K) * 255
        edge = cv2.dilate(shade, e(.7)) > 127
        put = np.where(out > 127, np.where(fat > 127, 0, 255), np.where(shade > 127, lines, np.where(edge, 255, 0))).astype(np.uint8)
        put = cv2.GaussianBlur(put, (0, 0), .7)
        # nothing shines through the letters
        self.blank = (cv2.resize(out, None, fx=1 / SS, fy=1 / SS, interpolation=cv2.INTER_AREA) > 127, int(y * D))
        t = int(y * K)
        l = self.layer(PEN)
        a, b = max(0, t), min(l.shape[0], t + put.shape[0])
        l[a:b] = np.maximum(l[a:b], put[a - t:b - t])

    def image(self):
        a = self.a.copy()
        alpha = self.alpha.copy()
        flow = noise(self.h * D, self.w * D, 5, 1, 1, .9)
        for c, l in self.ink.items():
            m = l.reshape(self.h * D, SS, self.w * D, SS).mean((1, 3)) / 255
            # a pen does not give the same amount of ink everywhere
            k = (m * np.clip(.80 + .34 * flow, 0, 1))[..., None]
            a = a * (1 - k) + rgb(c) * k
            alpha = np.maximum(alpha, m)
        a = np.round(np.clip(a, 0, 255)).astype(np.uint8)
        im = Image.fromarray(a, "RGB").quantize(96, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).convert("RGB")
        if alpha.min() < 1:
            im.putalpha(Image.fromarray(np.round(alpha * 255).astype(np.uint8), "L"))
        return im


ALL = lambda x, y: np.ones(len(x), bool)


def within(x, y, w, h, m=1.0):
    return lambda a, b: (a > x + m) & (a < x + w - m) & (b > y + m) & (b < y + h - m)


def button(p, r, down, twice=True):
    x, y, w, h = r
    p.box(x + 1, y + 1, w - 2.4, h - 2.4, twice=twice)
    if down:
        p.hatch(within(x, y, w, h, 2.6), x, y, w, h, HIGH, gap=3.4, width=4.4)
    else:  # a shadow along two sides
        p.pen([(x + 2.4, y + h - .5), (x + w - .6, y + h - .5), (x + w - .6, y + 2.2)], width=.8, over=0)


def icon(p, name, cx, cy, c=PEN):
    tri = lambda x, s: [(x, cy - 5), (x + 8.4 * s, cy), (x, cy + 5)]
    bar = lambda x: [(x, cy - 5), (x + 2.6, cy - 5), (x + 2.6, cy + 5), (x, cy + 5)]
    if name == "play": p.fill([(cx - 4, cy - 6), (cx + 6.4, cy), (cx - 4, cy + 6)], c)
    if name == "stop": p.fill([(cx - 5, cy - 5), (cx + 5, cy - 5), (cx + 5, cy + 5), (cx - 5, cy + 5)], c)
    if name == "pause": p.fill(bar(cx - 5), c); p.fill(bar(cx + 1.8), c)
    if name == "next": p.fill(tri(cx - 6, 1), c); p.fill([(cx + 3.4, cy - 5), (cx + 5.6, cy - 5), (cx + 5.6, cy + 5), (cx + 3.4, cy + 5)], c)
    if name == "previous": p.fill(tri(cx + 6, -1), c); p.fill([(cx - 5.6, cy - 5), (cx - 3.4, cy - 5), (cx - 3.4, cy + 5), (cx - 5.6, cy + 5)], c)
    if name == "menu":
        for k in (-3, 0, 3): p.pen([(cx - 4.5, cy + k), (cx + 4.5, cy + k)], c, 1.05, .15)
    if name == "skins":
        p.fill([(cx, cy - 4), (cx + 4.4, cy + .4), (cx - 4.4, cy + .4)], c, 1.0); p.pen([(cx - 4.4, cy + 3), (cx + 4.4, cy + 3)], c, 1.3, .1)


def tick_box(p, x, y, on, size=7):
    p.box(x, y, size, size, width=.85)
    if on:
        p.pen([(x + 1.4, y + size * .5), (x + size * .42, y + size - 1), (x + size + 1.6, y - 1.8)], RED, 1.45, .15)


@thing
def label(p, name, text, down, led=None):
    x, y, w, h = r = rect(name)
    button(p, r, down and led is None, twice=led is None)
    if led is None:
        p.text(x + w / 2 - .4, y + h / 2 - 3.6, text, RED if down else PEN, 10, "m", .25)
    else:
        tick_box(p, x + 3.6, y + h / 2 - 3.8, led)
        p.text(x + 12.6 + (w - 15) / 2, y + h / 2 - 3.6, text, PEN, 10, "m", .25)


@thing
def groove(p, r, filled, vertical=False, center=False):
    x, y, w, h = r
    if vertical:
        cx = x + w / 2
        p.pen([(cx, y + 1), (cx, y + h - 1)], width=1.0)
        for k in range(8):
            p.pen([(cx - (4 if k % 4 else 6), y + 4 + k * (h - 8) / 7), (cx - 1.6, y + 4 + k * (h - 8) / 7)], width=.7, wobble=.1, over=.2)
        if filled:
            t = np.arange(y + h - 1.5, y + 1, -1.25)
            p.pen(np.stack([cx + np.where(np.arange(len(t)) % 2, 3.0, .6) + p.r.uniform(-.3, .3, len(t)), t], 1), RED, .85, .1, 0)
        return
    cy = y + h / 2
    p.pen([(x + 1, cy - 2.4), (x + w - 1.4, cy - 2.4)], width=.85)
    p.pen([(x + w - 1.4, cy - 2.4), (x + w - 1.4, cy + 2.6)], width=.85)
    p.pen([(x + w - 1.4, cy + 2.6), (x + 1, cy + 2.6)], width=.85)
    p.pen([(x + 1, cy + 2.6), (x + 1, cy - 2.4)], width=.85)
    if filled:
        t = np.arange(x + 2.4, x + w - 2, 1.3)
        p.pen(np.stack([t, cy + np.where(np.arange(len(t)) % 2, 2.0, -1.7) + p.r.uniform(-.25, .25, len(t))], 1), RED, .85, .1, 0)


def display(p, x, y, w, h):
    p.box(x, y, w, h, twice=True, width=1.05)
    for k in range(4):  # a little shine in the corner
        p.pen([(x + 3 + k * 3, y + 1.6), (x + 1.6, y + 3 + k * 3)], width=.6, wobble=.1, over=0)


# ------------------------------------------------------------ what one draws when nobody is looking

def cube(p, x, y, s=7.5):
    o = s * .42
    p.box(x, y + o, s, s, width=.8)
    p.pen([(x, y + o), (x + o, y), (x + s + o, y), (x + s + o, y + s), (x + s, y + s + o)], width=.8, over=0)
    p.pen([(x + s, y + o), (x + s + o, y)], width=.8, over=0)


def spiral(p, x, y, r=5.4):
    t = np.linspace(0, 1, 70)
    p.pen(np.stack([x + np.cos(t * 19) * r * t, y + np.sin(t * 19) * r * t], 1), width=.8, wobble=.1, over=0)


def headphones(p, x, y, c=PEN):
    """A face that would rather listen to music."""
    p.round(x, y, 5.6, 5.8, c, width=.85)
    for k in (-2, 2): p.pen([(x + k, y - 1.8), (x + k, y - .4)], c, 1.1, .05, 0)
    p.pen([(x - 2.6, y + 1.8), (x - 1, y + 3), (x + 1.2, y + 3), (x + 2.8, y + 1.6)], c, .8, .1, 0)
    a = np.linspace(np.pi, 2 * np.pi, 20)
    p.pen(np.stack([x + np.cos(a) * 7, y - .8 + np.sin(a) * 7.2], 1), RED, 1.0, .1, 0)
    for k in (-1, 1): p.fill([(x + k * 5.9 - 1.3, y - 1.6), (x + k * 5.9 + 1.3, y - 1.6), (x + k * 5.9 + 1.3, y + 2.6), (x + k * 5.9 - 1.3, y + 2.6)], RED, .9)


def notes(p, x, y):
    p.pen([(x, y + 7), (x + .4, y), (x + 6, y - 1.4), (x + 5.8, y + 5.6)], width=.95, over=0)
    p.fill([(x - 2.4, y + 7), (x - .8, y + 5.8), (x + .3, y + 6.8), (x - 1, y + 8.4)], gap=.8)
    p.fill([(x + 3.4, y + 5.8), (x + 5, y + 4.6), (x + 6, y + 5.6), (x + 4.8, y + 7.2)], gap=.8)


def noughts(p, x, y, s=3.5):
    for k in (1, 2):
        p.pen([(x + k * s, y), (x + k * s, y + 3 * s)], width=.7, wobble=.15)
        p.pen([(x, y + k * s), (x + 3 * s, y + k * s)], width=.7, wobble=.15)
    for cx, cy, o in ((0, 0, 1), (1, 1, 0), (2, 0, 1), (1, 0, 0), (1, 2, 1), (0, 2, 0), (2, 2, 0)):
        a, b = x + (cx + .5) * s, y + (cy + .5) * s
        if o: p.round(a, b, 1, 1, RED, width=.65)
        else: p.pen([(a - .9, b - .9), (a + .9, b + .9)], PEN, .65, .05, 0); p.pen([(a + .9, b - .9), (a - .9, b + .9)], PEN, .65, .05, 0)


def coffee(p, cx, cy, r):
    """Somebody put a mug down here."""
    y, x = np.mgrid[0:p.a.shape[0], 0:p.a.shape[1]] / D
    far = np.hypot(x - cx, y - cy) + (noise(p.a.shape[0], p.a.shape[1], 8, 1, 1, 1.5) - .5) * 1.4
    ang = np.arctan2(y - cy, x - cx)
    k = np.exp(-((far - r) / .9) ** 2) * (.55 + .35 * np.sin(ang * 1.3 + .6)) + np.exp(-((far - r + 2.2) / 2.6) ** 2) * .22
    k = np.clip(k, 0, 1)[..., None] * .42
    p.a = p.a * (1 - k) + p.a * rgb("#B98A4E") / 255 * k


def frame_line(p, x, y0, y1):
    """An upright line that meets itself again every 96 units, because the list is repeated downwards."""
    t = np.arange(y0, y1 + .5, 1.5)
    p.pen(np.stack([x + .35 * np.sin((t - y0) / 96 * 2 * np.pi * 2) + .2 * np.sin((t - y0) / 96 * 2 * np.pi * 5), t], 1), width=1.05, wobble=0, over=0)


def panel(down, bare=False):
    p = Page(seed=4)
    p.bare = bare
    coffee(p, 214, 268, 31)
    # ------------------------------------------------------------- player
    p.bubble(-1, "FACEPLATE", 13)
    with part(p):
        for n in ("menu", "skins"):
            x, y, w, h = r = rect(n)
            button(p, r, down, twice=False)
            icon(p, n, x + w / 2 - .5, y + h / 2 - .3, RED if n == "skins" else PEN)
    display(p, 8, 22, 253, 61)
    p.pen([(102.5, 25), (102.5, 81)], width=.8)
    p.pen([(106, 64), (220, 64)], width=.7)
    with part(p):
        x, y, w, h = rect("cover")
        p.box(x - .6, y - .6, w + 1.2, h + 1.2)
        p.pen([(x, y), (x + w, y + h)], width=.6); p.pen([(x + w, y), (x, y + h)], width=.6)
    groove(p, rect("volume"), down)
    groove(p, rect("balance"), down, center=True)
    label(p, "eqToggle", "EQ", down, down)
    label(p, "listToggle", "PL", down, down)
    groove(p, rect("seek"), down)
    with part(p):
        for n in ("previous", "play", "pause", "stop", "next"):
            x, y, w, h = r = rect(n)
            button(p, r, down)
            icon(p, n, x + w / 2 - .4, y + h / 2 - .4, RED if down else PEN)
    label(p, "shuffle", "shuffle", down, down)
    label(p, "repeat", "repeat", down, down)
    # ------------------------------------------------------------- equalizer
    oy = ORIGIN["eq"]
    p.pen([(1, oy), (269, oy)], width=.8, wobble=.5)
    w = p.text(135, oy + 5, "equalizer", RED if down else PEN, 14, "m", .45)
    for k in (0, 1.8):
        p.pen([(135 - w / 2, oy + 16.6 + k), (135 + w / 2, oy + 16.2 + k)], RED, .8)
    cube(p, 12, oy + 4)
    noughts(p, 246, oy + 4)
    label(p, "eqOn", "on", down, down)
    label(p, "presets", "presets", down)
    with part(p):
        x, y, w, h = rect("curve")
        p.box(x + .8, y + .8, w - 1.8, h - 1.8, twice=True)
    names = ["preamp"] + [f"band{i}" for i in range(10)]
    for n in names:
        groove(p, rect(n), down, vertical=True)
    for t, n in zip(["pre", "60", "170", "310", "600", "1k", "3k", "6k", "12k", "14k", "16k"], names):
        x, y, w, h = rect(n)
        p.text(x + w / 2, y + h + 3.4, t, PEN, 10, "m", .2)
    # ------------------------------------------------------------- playlist
    oy, body, f, y = ORIGIN["listTitle"], LAYOUT["list"]["body"], ORIGIN["listFooter"], ORIGIN["listBody"]
    p.pen([(1, oy), (269, oy)], width=.8, wobble=.5)
    w = p.text(135, oy + 4, "my songs", RED if down else PEN, 14, "m", .45)
    p.pen([(135 - w / 2, oy + 15.4), (135 + w / 2, oy + 15)], RED, .8)
    notes(p, 16, oy + 6); headphones(p, 254, oy + 9.6); spiral(p, 36, oy + 9)
    p.a[y * D:f * D] = rgb(PAPER)
    p.squares(y, f, 4)
    frame_line(p, 7, y, f)
    frame_line(p, 263, y, f)
    p.pen([(6.6, y - 1.2), (263.6, y - 1.2)], width=1.05, wobble=.15)
    p.pen([(6.6, f + 1.6), (263.6, f + 1.6)], width=1.05, wobble=.15)
    for l in p.ink.values():  # nothing from above or below may lie in the part that is repeated
        keep = np.zeros(l.shape[1], bool); keep[int(4 * K):int(10 * K)] = keep[int(260 * K):int(266 * K)] = True
        l[y * K:f * K, ~keep] = 0
    for n, t in (("library", "library"), ("add", "add"), ("remove", "remove"), ("save", "lists")):
        label(p, n, t, down)
    with part(p):
        x, y, w, h = rect("total")
        p.box(x + .8, y + .8, w - 1.8, h - 1.8, twice=True)
    return p


def knob(p, x, y, w, h, lines=1, upright=True):
    """A piece of paper of its own, so that nothing shines through."""
    p.alpha[int((y + .6) * D):int((y + h - .6) * D), int((x + .6) * D):int((x + w - .6) * D)] = 1
    p.a[int((y + .6) * D):int((y + h - .6) * D), int((x + .6) * D):int((x + w - .6) * D)] = rgb("#FFFFFF")
    p.box(x + 1, y + 1, w - 2, h - 2, twice=True, width=1.0)
    for k in range(lines):
        o = (k - (lines - 1) / 2) * 3.6
        p.pen([(x + w / 2 + o, y + 4), (x + w / 2 + o, y + h - 4)] if upright else [(x + 4, y + h / 2 + o), (x + w - 4, y + h / 2 + o)], RED, 1.05, .1, 0)


def strip():
    p = Page(W, STRIP, paper=False, seed=9)
    colors = {"text": PEN, "dim": "#5F6FBE", "playing": RED, "selection": HIGH, "display": PEN, "accent": RED, "low": PEN, "mid": PEN, "high": RED}
    w = LAYOUT["well"]
    for k, c in colors.items():
        x, y = LAYOUT["wells"][k]["x"] * D, w["y"] * D
        p.a[y:y + w["h"] * D, x:x + w["w"] * D] = rgb(c)
        p.alpha[y:y + w["h"] * D, x:x + w["w"] * D] = 1
    for n, k in LAYOUT["knobs"].items():
        knob(p, k["x"], k["y"], k["w"], k["h"], 3 if n == "seek" else 1, n != "eq")
    return p


def window():
    p = Page(W, 64, seed=12)
    p.a[:] = rgb(PAPER)
    p.squares(0, 34, 2)
    p.alpha[34 * D:] = 0
    p.pen([(-1, 15), (271, 15)], RED, .9, .35)
    p.pen([(-1, 16.8), (271, 16.8)], RED, .9, .35)
    for x, down in ((0, False), (50, True)):
        p.a[37 * D:59 * D, (x + 1) * D:(x + 47) * D] = rgb("#FFFFFF" if not down else HIGH)
        p.alpha[37 * D:59 * D, (x + 1) * D:(x + 47) * D] = 1
        p.box(x + 1, 37, 45.6, 21.6, twice=True)
    p.a[36 * D:60 * D, 100 * D:148 * D] = rgb(PAPER)
    p.alpha[36 * D:60 * D, 100 * D:148 * D] = 1
    p.box(101, 37, 46, 22, twice=False)
    for x, on in ((150, False), (164, True)):
        p.a[37 * D:47 * D, (x + 1) * D:(x + 11) * D] = rgb("#FFFFFF")
        p.alpha[37 * D:47 * D, (x + 1) * D:(x + 11) * D] = 1
        p.box(x + 1.4, 38.4, 8.4, 8.4, width=.9)
        if on: p.pen([(x + 3, 42), (x + 5.4, 45.4), (x + 11, 37)], RED, 1.6, .1, 0)
    p.a[36 * D:60 * D, 178 * D:188 * D] = rgb("#FFFFFF")
    p.alpha[37 * D:59 * D, 179 * D:187 * D] = 1
    p.box(179, 37, 8, 22, width=.95)
    p.hatch(within(179, 37, 8, 22, .8), 179, 37, 8, 22, gap=1.9)
    for x, full in ((190, False), (230, True)):
        p.a[37 * D:44 * D, (x + 1) * D:(x + 37) * D] = rgb(PAPER)
        p.alpha[37 * D:44 * D, (x + 1) * D:(x + 37) * D] = 1
        groove(p, (x, 36, 38, 9), full)
    return p


if __name__ == "__main__":
    art = [p.image() for p in (panel(False), panel(True), strip(), window(), panel(False, True))]
    if len(sys.argv) > 1:
        d = D
        prev = Image.new("RGB", (W * d * 2 + 40, art[0].height + 64 * d), "#3A6EA5")
        for im, at in zip(art, ((0, 0), (W * d + 40, 0), (0, art[0].height), (W * d + 40, art[0].height))):
            prev.paste(im, at, im if im.mode == "RGBA" else None)
        prev.resize((prev.width * 3 // 4, prev.height * 3 // 4), Image.LANCZOS).save(sys.argv[1])
    save("ballpoint", *art[:3], {
        "format": 1, "name": "Ballpoint", "author": "Faceplate", "license": "CC0-1.0",
        "fonts": {k: {"file": "ballpoint.ttf", "size": s} for k, s in (("display", 13), ("small", 10), ("list", 12), ("clock", 27))},
        "spectrum": [PEN, PEN, PEN, RED], "curve": [RED], "tile": True, "colors": {"peak": RED},
    }, {"window.png": art[3], "bare.png": art[4]})
