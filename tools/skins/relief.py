# SPDX-License-Identifier: GPL-3.0-or-later
"""Small three-dimensional things for skins: a shape becomes a height, a height catches the light, and the result is
made small the way renders were in 2000. Light comes from the top left, as everywhere else."""
import numpy as np
from pixels import rgb

SS = 4  # so many samples across every pixel
LIGHT = np.array([-.48, -.62, .62]) / np.linalg.norm([-.48, -.62, .62])


def grid(w, h):
    y, x = np.mgrid[0:h * SS, 0:w * SS]
    return (x + .5) / SS, (y + .5) / SS


def rounded(w, h, r, inset=0.0):
    """How deep inside a rounded rectangle every sample lies, in pixels; below 0 is outside."""
    x, y = grid(w, h)
    r = min(r, w / 2 - inset, h / 2 - inset)
    qx, qy = np.abs(x - w / 2) - (w / 2 - inset - r), np.abs(y - h / 2) - (h / 2 - inset - r)
    return r - (np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0))


def disc(w, h, inset=0.0):
    x, y = grid(w, h)
    k = np.hypot((x - w / 2) / (w / 2 - inset), (y - h / 2) / (h / 2 - inset))
    return (1 - k) * min(w, h) / 2


def dome(d, r):
    """A quarter round edge of radius r, flat further in."""
    t = np.clip(d, 0, r)
    return np.sqrt(np.maximum(r * r - (r - t) ** 2, 0))


def normals(height):
    gy, gx = np.gradient(height * SS)
    n = np.stack([-gx, -gy, np.ones_like(height)], -1)
    return n / np.linalg.norm(n, axis=-1, keepdims=True)


def soft(a, r):
    """Blur, r in pixels."""
    k = max(1, int(r * SS))
    for axis in (0, 1):
        for _ in range(2):
            c = np.cumsum(np.concatenate([np.repeat(np.take(a, [0], axis), k + 1, axis), a, np.repeat(np.take(a, [-1], axis), k, axis)], axis), axis)
            n = a.shape[axis]
            a = (np.take(c, range(2 * k + 1, 2 * k + 1 + n), axis) - np.take(c, range(0, n), axis)) / (2 * k + 1)
    return a


def lit(height, base, ambient=.45, diffuse=.75, gloss=.8, shine=40, sky=.25):
    """Shiny opaque material. base: a colour or a picture of colours."""
    n = normals(height)
    base = np.broadcast_to(rgb(base) if isinstance(base, str) else base, (*height.shape, 3))
    d = np.clip(n @ LIGHT, 0, 1)
    half = LIGHT + np.array([0, 0, 1])
    s = np.clip(n @ (half / np.linalg.norm(half)), 0, 1) ** shine
    out = base * (ambient + diffuse * d)[..., None]
    # what faces up mirrors a bright ceiling
    out = out + 255 * (sky * np.clip(-n[..., 1], 0, 1) ** 2)[..., None]
    return out + (255 * gloss * s)[..., None]


def gel(d, base, r, glow=.55, cap=.75):
    """Clear coloured plastic or jelly: dark where it is thick at the rim, light gathers opposite the lamp, a window is mirrored on top."""
    h, w = d.shape
    y, x = np.mgrid[0:h, 0:w]
    x, y = x / w, y / h
    c = rgb(base)
    inside = np.clip(d / r, 0, 1)
    gather = np.clip((x * .35 + y * .9) - .25, 0, 1)
    out = c[None, None] * (.42 + .5 * inside + glow * gather * inside)[..., None]
    out += 255 * (.32 * glow * gather ** 2 * inside)[..., None] * (c / 255 * .6 + .4)
    # the mirrored window: a flat ellipse near the upper edge that fades downwards
    top = np.clip(1 - ((x - .5) / .40) ** 2 - ((y - .27) / .21) ** 2, 0, 1)
    fade = np.clip(1.15 - y / .5, 0, 1)
    k = np.clip(top * 5, 0, 1) * fade * cap * (inside > .25)
    return out * (1 - k[..., None]) + 255 * k[..., None]


def small(picture, d):
    """Averaged down to real pixels, with the share of every pixel that the shape covers."""
    m = np.clip(d * SS + .5, 0, 1)
    h, w = m.shape[0] // SS, m.shape[1] // SS
    box = lambda a: a.reshape(h, SS, w, SS, *a.shape[2:]).mean((1, 3))
    a = box(m)
    p = box(np.clip(picture, 0, 255) * m[..., None]) / np.maximum(a, 1e-6)[..., None]
    return p, a
