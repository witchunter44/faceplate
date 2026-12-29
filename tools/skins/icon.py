# SPDX-License-Identifier: CC0-1.0
"""The launcher icon: a square bitten out of the front of a car stereo. Usage: icon.py [preview.png]"""
import sys
import numpy as np
from PIL import Image
from pixels import *
import deck2000 as deck

N = 108  # one pixel for every dp of an adaptive icon; launchers show the middle 72


def background():
    s = Sheet(N, N)
    s.hgrad(0, 0, N, N, ["#262A3C", "#3C425C", "#4A5170", "#3A4059", "#242838"])
    s.add(0, 0, (noise(N, N, 5, kx=.12, ky=5, beta=.7) - .5) * 20)
    s.vgrad(0, 0, N, N, ["#8088A8", "#000000"], np.full((N, N), .16))
    return s


def front(s):
    # the display with a spectrum on it
    x, y, w, h = 28, 29, 52, 26
    s.frame(x - 2, y - 2, w + 4, h + 4, "#0B0D14")
    s.hline(x - 2, y + h + 1, w + 4, "#8A92B2")
    s.vline(x + w + 1, y - 2, h + 4, "#6A7090")
    s.fill(x - 1, y - 1, w + 2, h + 2, "#000000")
    s.a[y:y + h:2, x:x + w:2] = rgb("#0A240A")
    for i, n in enumerate((3, 5, 7, 6, 4, 5, 3, 2)):
        for k in range(n):
            s.fill(x + 3 + i * 6, y + h - 5 - k * 3, 4, 2, ["#0AA00A", "#10C010", "#2FD91A", "#7BE01E", "#CFE024", "#F0B028", "#F06A28"][k])
    # a slider of gold on a green track
    y = 63
    s.fill(28, y, 52, 5, "#0B0D14")
    s.hline(28, y + 4, 52, "#6A7090")
    for i in range(16):
        s.fill(29 + i * 2, y + 1, 1, 2, "#19C81F")
    s.fill(28, y + 1, 32, 2, "#19B81F")
    s.frame(55, y - 5, 14, 14, "#0B0D14")
    s.vgrad(56, y - 4, 12, 12, [(0, "#FFF6C8"), (1, "#F3DE9A"), (5, "#D8BE72"), (6, "#C6A95A"), (10, "#A88B42"), (11, "#6E5823")])
    for k in (0, 3, 6):
        s.vline(58 + k, y - 1, 6, "#6E5823")
        s.vline(59 + k, y - 1, 6, "#FFF6C8")
    # the slot for taking the front off
    for k, w in enumerate((2, 4, 6, 8)):
        s.fill(54 - w // 2, 75 + k, w, 1, "#E9D28A")
    s.fill(50, 80, 8, 2, "#E9D28A")


def main():
    back = background()
    base = back.image()
    full = background()
    front(full)
    pic = full.image()
    # everything the front has painted goes to the front layer
    a, b = np.array(base).astype(int), np.array(pic)
    alpha = (np.abs(a - b.astype(int)).max(2) > 0) * 255
    top = Image.fromarray(np.dstack([b, alpha]).astype(np.uint8), "RGBA")
    res = ROOT / "app/src/main/res"
    for name, up, down in (("mdpi", 1, 1), ("hdpi", 3, 2), ("xhdpi", 2, 1), ("xxhdpi", 3, 1), ("xxxhdpi", 4, 1)):
        d = res / f"mipmap-{name}"
        d.mkdir(exist_ok=True)
        for im, file in ((base, "ic_back"), (top, "ic_front")):
            big = im.resize((N * up, N * up), 0)
            (big if down == 1 else big.resize((N * up // down,) * 2, Image.BOX)).save(d / f"{file}.png", optimize=True)
    (res / "mipmap-anydpi-v26/ic_launcher.xml").write_text("""<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_back" />
    <foreground android:drawable="@mipmap/ic_front" />
    <monochrome android:drawable="@drawable/ic_mono" />
</adaptive-icon>
""", "utf-8", newline="\n")
    # for the store: a little closer, eight pixels for every one
    pic.crop((22, 22, 86, 86)).resize((512, 512), 0).convert("RGB").save(ROOT / "store/graphics/icon-512.png", optimize=True)
    if len(sys.argv) > 1:
        mid = pic.crop((18, 18, 90, 90))
        out = Image.new("RGB", (72 * 6 + 200, 72 * 6), "#fff")
        out.paste(mid.resize((432, 432), 0), (0, 0))
        m = Image.new("L", (432, 432), 0)
        from PIL import ImageDraw
        ImageDraw.Draw(m).ellipse((0, 0, 431, 431), fill=255)
        small = mid.resize((432, 432), 0)
        round_ = Image.new("RGB", (432, 432), "#fff")
        round_.paste(small, (0, 0), m)
        out.paste(round_.resize((144, 144), Image.LANCZOS), (450, 20))
        out.paste(round_.resize((48, 48), Image.LANCZOS), (450, 190))
        out.save(sys.argv[1])


if __name__ == "__main__":
    main()
