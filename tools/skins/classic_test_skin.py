# SPDX-License-Identifier: GPL-3.0-or-later
"""Draws a skin in the classic .wsz format, with artwork of its own, for testing the import: classic_test_skin.py out.wsz"""
import io, sys, zipfile
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

FONT = ImageFont.truetype(str(Path(__file__).resolve().parents[2] / 'skin/assets/fonts/silkscreen.ttf'), 8)
CAP = FONT.getbbox('H')[1]  # the row where capital letters begin
BASE, LIGHT, DARK, INK, GLASS, GLOW = (176, 96, 52), (236, 168, 112), (92, 40, 20), (24, 10, 6), (18, 26, 22), (255, 214, 120)


def new(w, h, c=BASE): return Image.new('RGB', (w, h), c)


def bevel(im, x, y, w, h, face=BASE, down=False):
    d = ImageDraw.Draw(im)
    a, b = (DARK, LIGHT) if down else (LIGHT, DARK)
    d.rectangle((x, y, x + w - 1, y + h - 1), fill=tuple(int(c * .8) for c in face) if down else face)
    d.line((x, y, x + w - 1, y), fill=a); d.line((x, y, x, y + h - 1), fill=a)
    d.line((x, y + h - 1, x + w - 1, y + h - 1), fill=b); d.line((x + w - 1, y, x + w - 1, y + h - 1), fill=b)


def word(im, x, y, w, h, text, color=INK, shift=0):
    d = ImageDraw.Draw(im); d.fontmode = '1'
    d.text((x + (w - d.textlength(text, font=FONT)) // 2 + shift, y + h // 2 - 5 + shift), text, font=FONT, fill=color)


def well(im, x, y, w, h):
    d = ImageDraw.Draw(im)
    d.rectangle((x - 1, y - 1, x + w, y + h), outline=DARK, fill=GLASS); d.line((x, y + h, x + w, y + h), fill=LIGHT); d.line((x + w, y, x + w, y + h), fill=LIGHT)


def title(w, text, active):
    im = new(w, 14, (120, 56, 30) if active else (140, 84, 58)); d = ImageDraw.Draw(im)
    for y in (4, 7, 10):
        d.line((20, y, w - 36, y), fill=LIGHT if active else BASE)
    t = int(d.textlength(text, font=FONT)); d.rectangle(((w - t) // 2 - 5, 2, (w + t) // 2 + 4, 12), fill=(120, 56, 30) if active else (140, 84, 58))
    word(im, 0, 1, w, 13, text, GLOW if active else INK)
    return im


def ramp(t): return tuple(int(a + (b - a) * t) for a, b in zip((90, 190, 90), (240, 80, 40)))


def sheets():
    out = {}
    m = new(275, 116); d = ImageDraw.Draw(m)
    for y in range(116): d.line((0, y, 274, y), fill=tuple(int(c * (1.12 - .3 * y / 116)) for c in BASE))
    well(m, 9, 21, 93, 45); well(m, 108, 22, 160, 14); well(m, 109, 41, 19, 10); well(m, 154, 41, 14, 10)
    for y in (3, 8): d.rectangle((73, 26 + y, 75, 28 + y), fill=GLOW)
    word(m, 130, 41, 22, 10, 'kbps'); word(m, 169, 41, 18, 10, 'khz'); word(m, 250, 89, 16, 16, '*', GLOW)
    out['main'] = m
    b = new(136, 36)
    signs = {0: [((15, 5), (15, 12), (10, 8.5)), ((9, 5), (9, 12), (4, 8.5))], 23: [((8, 4), (8, 13), (16, 8.5))], 46: [((7, 4), (9, 4), (9, 13), (7, 13)), ((13, 4), (15, 4), (15, 13), (13, 13))], 69: [((7, 5), (15, 5), (15, 12), (7, 12))], 92: [((6, 5), (6, 12), (11, 8.5)), ((12, 5), (12, 12), (17, 8.5))]}
    for row in (0, 1):
        for x, w in ((0, 23), (23, 23), (46, 23), (69, 23), (92, 22)):
            bevel(b, x, 18 * row, w, 18, down=row == 1)
            for p in signs[x]: ImageDraw.Draw(b).polygon([(x + px + row, 18 * row + py + row) for px, py in p], fill=INK)
        bevel(b, 114, 16 * row, 22, 16, down=row == 1); ImageDraw.Draw(b).polygon([(125 + row, 3 + 16 * row + row), (131 + row, 8 + 16 * row + row), (119 + row, 8 + 16 * row + row)], fill=INK); ImageDraw.Draw(b).rectangle((119 + row, 10 + 16 * row + row, 131 + row, 11 + 16 * row + row), fill=INK)
    out['cbuttons'] = b
    t = new(344, 87); t.paste(title(275, 'COPPER KETTLE', True), (27, 0)); t.paste(title(275, 'COPPER KETTLE', False), (27, 15))
    for x, y in ((0, 0), (9, 0), (18, 0), (0, 18)):
        bevel(t, x, y, 9, 9); bevel(t, x if y == 0 else 9, 9 if y == 0 else 18, 9, 9, down=True)
    bevel(t, 304, 0, 8, 43); out['titlebar'] = t
    s = new(92, 85)
    for i, (y, on, dn) in enumerate(((0, 0, 0), (15, 0, 1), (30, 1, 0), (45, 1, 1))):
        for x, w, n in ((0, 28, 'REP'), (28, 47, 'SHUFFLE')): bevel(s, x, y, w, 15, down=bool(dn)); word(s, x, y, w, 15, n, GLOW if on else INK, dn)
    for x0, dn in ((0, 0), (46, 1)):
        for y, on in ((61, 0), (73, 1)):
            for x, n in ((0, 'EQ'), (23, 'PL')): bevel(s, x0 + x, y, 23, 12, down=bool(dn)); word(s, x0 + x, y, 23, 12, n, GLOW if on else INK, dn)
    out['shufrep'] = s
    for name, x0, w in (('volume', 0, 68), ('balance', 9, 38)):
        v = new(68, 433)
        for i in range(28): well(v, x0 + 1, i * 15 + 4, w - 2, 5); ImageDraw.Draw(v).rectangle((x0 + 1, i * 15 + 5, x0 + w - 2, i * 15 + 7), fill=ramp(i / 27))
        bevel(v, 15, 422, 14, 11, LIGHT); bevel(v, 0, 422, 14, 11, LIGHT, True); out[name] = v
    p = new(307, 10); well(p, 1, 2, 246, 6); bevel(p, 248, 0, 29, 10, LIGHT); bevel(p, 278, 0, 29, 10, LIGHT, True); out['posbar'] = p
    x = new(155, 18, GLASS)
    for r, row in enumerate(('ABCDEFGHIJKLMNOPQRSTUVWXYZ"@   ', '0123456789 .:()-\'!_+\\/[]^&%,=$#', '   ?*')):
        for i, ch in enumerate(row):
            g = Image.new('L', (12, 10)); dd = ImageDraw.Draw(g); dd.fontmode = '1'; dd.text((0, 0), ch, font=FONT, fill=255); box = g.getbbox()
            if box: g = g.crop((box[0], CAP, min(box[2], box[0] + 5), CAP + 6)); x.paste(Image.new('RGB', g.size, GLOW), (i * 5, r * 6), g)
    out['text'] = x
    n = new(99, 13, GLASS); nd = ImageDraw.Draw(n)
    seg = {'0': 'abcdef', '1': 'bc', '2': 'abged', '3': 'abgcd', '4': 'fgbc', '5': 'afgcd', '6': 'afgedc', '7': 'abc', '8': 'abcdefg', '9': 'abcdfg'}
    lines = {'a': (1, 0, 7, 1), 'd': (1, 11, 7, 12), 'g': (1, 5, 7, 6), 'f': (0, 1, 1, 6), 'b': (7, 1, 8, 6), 'e': (0, 6, 1, 11), 'c': (7, 6, 8, 11)}
    for k, v in seg.items():
        for q in v: a = lines[q]; nd.rectangle((int(k) * 9 + a[0], a[1], int(k) * 9 + min(a[2], 7), a[3]), fill=GLOW)
    out['numbers'] = n
    o = new(56, 24, GLASS)
    for y, c in ((0, GLOW), (12, (90, 80, 50))): word(o, 0, y, 29, 12, 'stereo', c); word(o, 29, y, 27, 12, 'mono', c)
    out['monoster'] = o
    a = new(42, 9, GLASS); ad = ImageDraw.Draw(a); ad.polygon([(2, 0), (2, 8), (6, 4)], fill=GLOW); ad.rectangle((10, 1, 12, 7), fill=GLOW); ad.rectangle((14, 1, 16, 7), fill=GLOW); ad.rectangle((20, 1, 26, 7), fill=GLOW); out['playpaus'] = a
    e = new(275, 315); ed = ImageDraw.Draw(e)
    for i, label in enumerate(['PRE'] + ['60', '170', '310', '600', '1K', '3K', '6K', '12K', '14K', '16K']): word(e, (21 if i == 0 else 60 + 18 * i) - 4, 102, 22, 10, label)
    well(e, 86, 17, 113, 19)
    e.paste(title(275, 'EQUALIZER', True), (0, 134)); e.paste(title(275, 'EQUALIZER', False), (0, 149)); bevel(e, 0, 116, 9, 9)
    for x0, on, dn in ((10, 0, 0), (69, 1, 0), (128, 0, 1), (187, 1, 1)): bevel(e, x0, 119, 26, 12, down=bool(dn)); word(e, x0, 119, 26, 12, 'ON', GLOW if on else INK); bevel(e, x0 + 26, 119, 32, 12, down=bool(dn)); word(e, x0 + 26, 119, 32, 12, 'AUTO', GLOW if on else INK)
    for i in range(28): x0, y0 = 13 + i % 14 * 15, 164 + i // 14 * 65; ed.rectangle((x0, y0, x0 + 13, y0 + 62), fill=BASE); well(e, x0 + 5, y0 + 1, 4, 61); ed.rectangle((x0 + 5, y0 + 1, x0 + 8, y0 + 61), fill=ramp(i / 27))
    bevel(e, 0, 164, 11, 11, LIGHT); bevel(e, 0, 176, 11, 11, LIGHT, True)
    for y, dn in ((164, 0), (176, 1)): bevel(e, 224, y, 44, 12, down=bool(dn)); word(e, 224, y, 44, 12, 'PRESETS', INK, dn)
    ed.rectangle((0, 294, 112, 312), fill=GLASS)
    for i in range(19): ed.point((115, 294 + i), fill=ramp(1 - i / 18))
    ed.line((0, 314, 112, 314), fill=DARK); out['eqmain'] = e
    l = new(280, 186); bar = title(275, 'PLAYLIST', True).resize((275, 20), Image.NEAREST)
    l.paste(bar.crop((0, 0, 25, 20)), (0, 0)); l.paste(bar.crop((87, 0, 187, 20)), (26, 0)); l.paste(bar.crop((30, 0, 55, 20)), (127, 0)); l.paste(bar.crop((250, 0, 275, 20)), (153, 0)); bevel(l, 0, 42, 12, 29); bevel(l, 31, 42, 20, 29)
    for i, n in enumerate(('ADD', 'REM', 'SEL', 'MISC')): bevel(l, 12 + 29 * i, 72 + 8, 22, 18); word(l, 12 + 29 * i, 80, 22, 18, n)
    well(l, 126 + 5, 72 + 8, 94, 10); bevel(l, 126 + 106, 80, 22, 18); word(l, 126 + 106, 80, 22, 18, 'LIST'); out['pledit'] = l
    return out


def main(path):
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
        for i, (name, im) in enumerate(sheets().items()):
            b = io.BytesIO(); (im.quantize(256) if i % 2 else im).save(b, 'BMP')
            z.writestr(f'Copper Kettle/{name.upper() if i % 3 == 0 else name}.{"BMP" if i % 3 == 0 else "bmp"}', b.getvalue())
        z.writestr('Copper Kettle/VISCOLOR.TXT', '\n'.join([','.join(map(str, c)) + ', // colour' for c in [GLASS, (60, 60, 50)] + [ramp(1 - i / 15) for i in range(16)] + [GLOW] * 5 + [(255, 255, 240)]]))
        z.writestr('Copper Kettle/pledit.txt', '[Text]\r\nNormal=#E8C08A\r\nCurrent=#FFFFFF\r\nNormalBG=#1C120C\r\nSelectedBG=#7A3A1C\r\nFont=Arial\r\n')
        z.writestr('Copper Kettle/region.txt', '; rounded corners\r\n[Normal]\r\nNumPoints=8\r\nPointList=4,0 271,0 275,4 275,112 271,116 4,116 0,112 0,4\r\n')


main(sys.argv[1])
