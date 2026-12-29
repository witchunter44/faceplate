# SPDX-License-Identifier: CC0-1.0
"""The wide picture for the store: faceplates spread like cards on brushed steel, the first one still to be painted.
Takes the faces from store/screenshots and the empty sheet from docs/templates."""
import numpy as np
from PIL import Image
from pixels import *

GW, GH = 1024, 500
H = 438


def face(name):
    a = np.array(Image.open(ROOT / f"store/screenshots/{name}.png").convert("RGB"))
    return a[104:104 + H * 4:4, 2::4]


def main():
    s = Sheet(GW, GH)
    s.vgrad(0, 0, GW, GH, [(0, "#E9ECF1"), (1, "#C9CED8"), (90, "#B4BAC6"), (230, "#C3C8D2"), (330, "#A9AFBC"), (470, "#8D94A3"), (498, "#7A8191"), (499, "#4C5262")])
    s.add(0, 0, (noise(GH, GW, 11, kx=.05, ky=7, beta=.7) - .5) * 34)
    sheet = np.array(Image.open(ROOT / "docs/templates/sheet1-panel-small.png").convert("RGB"))[:H]
    faces = [sheet, face("phone-8-ballpoint"), face("phone-4-jelly"), face("phone-5-bathyscaphe"), face("phone-1-deck-2000")]
    y = 30
    for i, f in enumerate(faces):
        x = 326 + i * 100
        # short and hard, to the right and down
        for k, dark in ((5, .82), (4, .7), (3, .6), (2, .5), (1, .45)):
            a = s.a[y + k:y + k + H, x + k:x + k + 270 + (k > 2)]
            a[:] = a * dark ** .35
        s.frame(x - 1, y - 1, 272, H + 2, "#1A1D26")
        s.paste(x, y, f)
    # the name, stamped into the steel
    def big(x, y, t, k, font="silkscreen", size=8, spacing=0, c="#1C202B", shade="#F0F2F6"):
        m = np.kron(np.array(letters(t, font, size, spacing)) > 0, np.ones((k, k), bool))
        if shade:
            s.mask(x + 1, y + 1, m, shade)
        s.mask(x, y, m, c)
        return m.shape[1]
    x, w = 30, 266
    big(x, 34, "FACEPLATE", 5, spacing=0)
    s.fill(x, 78, w, 1, "#4C5262")
    s.fill(x, 79, w, 2, "#D8BE72")
    s.fill(x, 81, w, 1, "#6E5823")
    s.fill(x, 82, w, 1, "#F0F2F6")
    big(x, 98, "Plays nearly everything.", 2, "ostry-waski-11", 11, shade=None)
    big(x, 126, "Wears whatever you draw.", 2, "ostry-waski-11", 11, shade=None)
    # the plate with the data that sits on the back of such things
    y, h = 170, 298
    s.frame(x - 1, y - 1, w + 2, h + 2, "#3A3F4C")
    s.hline(x, y + h + 1, w, "#EEF0F4")
    s.vgrad(x, y, w, h, [(0, "#3E4454"), (1, "#2A2E3A"), (60, "#1E212B"), (200, "#232733"), (h - 2, "#191C25"), (h - 1, "#0E1016")])
    s.add(x, y, (noise(h, w, 5, kx=.05, ky=5, beta=.7) - .5) * 9)
    for sx in (x + 7, x + w - 18):
        for sy in (y + 7, y + h - 18):
            yy, xx = np.mgrid[0:11, 0:11] - 5
            r = np.hypot(xx, yy)
            s.mask(sx, sy, r <= 5.4, "#0B0C11")
            s.mask(sx, sy, r <= 4.4, "#8E95A6")
            s.mask(sx, sy, (r <= 4.4) & (xx + yy < -2), "#D9DDE6")
            s.mask(sx, sy, (r <= 4.4) & (np.abs(xx - yy) <= 0), "#22252F")
    rows = [("MUSIC PLAYER", "#D8BE72"), None, ("FLAC ALAC WAV AIFF", 0), ("APE WV TTA TAK DSD", 0), ("MP3 AAC OGG OPUS", 0), ("WMA MPC AC3 DTS", 0), ("MOD XM S3M IT", 0), None, ("FACES: PNG WSZ", 0), ("PEN AND PAPER", 0)]
    ty = y + 36
    for r in rows:
        if r is None:
            s.fill(x + 16, ty - 1, w - 32, 1, "#5A6174")
            s.fill(x + 16, ty, w - 32, 1, "#0C0E13")
            ty += 12
            continue
        m = np.kron(np.array(letters(r[0])) > 0, np.ones((2, 2), bool))
        s.mask(x + (w - m.shape[1]) // 2, ty, m, r[1] or "#C8CFDD")
        ty += 27
    s.image().save(ROOT / "store/graphics/feature-1024x500.png", optimize=True)


if __name__ == "__main__":
    main()
