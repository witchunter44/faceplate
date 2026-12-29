# SPDX-License-Identifier: CC0-1.0
"""Invented bands with short synthesized songs, covers and lyrics: something to look at on screenshots.

  python tools/make-demo-music.py <ffmpeg> <output directory>
"""
import pathlib, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from PIL import Image, ImageDraw

RATE = 44100
SONGS = [  # file, title, artist, album, year, genre, track, bpm, root, progression, seconds, seed
    ("Night Ferry/01 Harbour Lights.flac", "Harbour Lights", "Polaris Avenue", "Night Ferry", 2001, "Trance", 1, 136, 45, (0, 5, 3, 7), 214, 1),
    ("Night Ferry/02 Deck Seven.flac", "Deck Seven", "Polaris Avenue", "Night Ferry", 2001, "Trance", 2, 138, 43, (0, 3, 7, 5), 187, 2),
    ("Night Ferry/03 Crossing at Four.flac", "Crossing at Four", "Polaris Avenue", "Night Ferry", 2001, "Trance", 3, 134, 40, (0, 7, 3, 5), 242, 3),
    ("Dial Tone/01 56k Romance.mp3", "56k Romance", "Modem Kids", "Dial Tone", 1999, "Electropop", 1, 120, 48, (0, 9, 5, 7), 176, 4),
    ("Dial Tone/02 Busy Signal.mp3", "Busy Signal", "Modem Kids", "Dial Tone", 1999, "Electropop", 2, 124, 50, (0, 5, 9, 7), 163, 5),
    ("Glass Orchard/01 Low Tide.opus", "Low Tide", "Mirela Voss", "Glass Orchard", 2003, "Downtempo", 1, 88, 41, (0, 3, 8, 5), 251, 6),
    ("Glass Orchard/02 Orchard Street, 5 a.m..opus", "Orchard Street, 5 a.m.", "Mirela Voss", "Glass Orchard", 2003, "Downtempo", 2, 92, 46, (0, 8, 3, 7), 229, 7),
    ("Demos/garage take 3.ogg", "Garage (take 3)", "The Spare Fuses", "Demos", 2002, "Rock", 3, 148, 40, (0, 3, 5, 0), 142, 8),
]
LYRICS = ["Harbour lights go one by one", "The engine hums, the day is done", "Coffee in a paper cup", "Deck by deck the stars come up", "", "Carry me over, carry me slow", "Past every town that I used to know", "Carry me over, night ferry", "Under the lights of the harbour"]


def song(bpm, root, chords, seconds, seed):
    r = np.random.default_rng(seed)
    n = RATE * seconds
    out = np.zeros((n, 2), np.float32)
    beat = 60 / bpm
    def note(at, length, midi, kind, gain, pan=.5):
        i = int(at * RATE)
        m = min(int(length * RATE), n - i)
        if m <= 0: return
        t = np.arange(m, dtype=np.float32) / RATE
        f = 440 * 2 ** ((midi - 69) / 12)
        if kind == "pad": w = sum(np.sin(2 * np.pi * f * h * (1 + d) * t) / h for h in (1, 2, 3, 5) for d in (-.003, .003)) * np.minimum(1, t * 3) * np.minimum(1, (length - t) * 4)
        elif kind == "bass": w = (np.sin(2 * np.pi * f * t) + .5 * np.sign(np.sin(2 * np.pi * f * t)) * np.exp(-t * 9)) * np.exp(-t * 3)
        else: w = sum(np.sin(2 * np.pi * f * h * t) / h for h in range(1, 9)) * np.exp(-t * 7)
        w = w.astype(np.float32) * gain
        out[i:i + m, 0] += w * (1 - pan)
        out[i:i + m, 1] += w * pan
    def hit(at, kind, gain):
        i = int(at * RATE)
        m = min(int(.3 * RATE), n - i)
        if m <= 0: return
        t = np.arange(m, dtype=np.float32) / RATE
        if kind == "kick": w = np.sin(2 * np.pi * (48 * t + 9 * (1 - np.exp(-t * 32)))) * np.exp(-t * 11)
        else:
            w = r.standard_normal(m).astype(np.float32)
            w = np.diff(w, prepend=0) * np.exp(-t * (60 if kind == "hat" else 18))
        out[i:i + m] += (w * gain).astype(np.float32)[:, None]
    bars = int(seconds / (4 * beat)) + 1
    for b in range(bars):
        at = b * 4 * beat
        base = root + chords[b % 4]
        third = 3 if chords[b % 4] in (0, 5, 7) else 4
        full = 4 <= b < bars - 3
        for k, i in enumerate((12, 12 + third, 19)): note(at, 4 * beat, base + i, "pad", .05, .3 + .2 * k)
        for s in range(16):
            if full and s % 4 != 0: note(at + s * beat / 4, beat / 4, base - 12 if base > 40 else base, "bass", .16)
            if b % 8 > 1: note(at + s * beat / 4, beat / 2, base + 24 + (0, third, 7, 12)[(s * 3 + b) % 4], "lead", .05, .2 + .6 * (s % 2))
            if full and s % 2 == 0: hit(at + s * beat / 4, "hat", .05)
        for q in range(4):
            if full: hit(at + q * beat, "kick", .5)
            if full and q % 2: hit(at + q * beat, "snare", .12)
    fade = np.minimum(1, (n - np.arange(n)) / (RATE * 5))[:, None]
    return out * fade / np.abs(out).max() * .8


def cover(album, seed):
    r = np.random.default_rng(seed)
    im = Image.new("RGB", (600, 600))
    d = ImageDraw.Draw(im)
    if album == "Night Ferry":
        for y in range(600): d.line((0, y, 600, y), fill=(8, 14 + y // 14, 40 + y // 7) if y < 380 else (4, 22, 44))
        for _ in range(140): x, y = r.integers(0, 600), r.integers(0, 330); d.rectangle((x, y, x + 2, y + 2), fill=(200, 210, 255))
        d.polygon([(90, 350), (510, 350), (470, 410), (140, 410)], fill=(230, 232, 236))
        d.rectangle((160, 300, 430, 350), fill=(206, 210, 220)); d.rectangle((330, 250, 375, 300), fill=(214, 70, 40))
        for x in range(175, 425, 24): d.rectangle((x, 315, x + 12, 330), fill=(255, 214, 110))
        for k in range(40): x = r.integers(100, 500); y = 415 + k * 4; d.line((x, y, x + r.integers(20, 90), y), fill=(120, 120, 90), width=2)
    elif album == "Dial Tone":
        d.rectangle((0, 0, 600, 600), fill=(255, 122, 0))
        for k in range(12): d.ellipse((300 - 46 * k, 300 - 46 * k, 300 + 46 * k, 300 + 46 * k), outline=(255, 235, 200), width=12)
        for i in range(12): x, y = 192 + i % 3 * 80, 150 + i // 3 * 80; d.rounded_rectangle((x, y, x + 60, y + 60), 10, fill=(40, 30, 90))
    elif album == "Glass Orchard":
        for y in range(600): d.line((0, y, 600, y), fill=(210 - y // 6, 226 - y // 10, 200 - y // 5))
        for _ in range(26): x, y, s = r.integers(20, 580), r.integers(60, 420), r.integers(20, 60); d.ellipse((x - s, y - s, x + s, y + s), fill=(120, 170, 150), outline=(240, 250, 244), width=5)
        for x in (150, 300, 450): d.rectangle((x - 7, 300, x + 7, 600), fill=(70, 66, 60))
    else: return None
    return im


def make(job):
    ffmpeg, out, s = job
    file, title, artist, album, year, genre, track, bpm, root, chords, seconds, seed = s
    dest = out / file
    dest.parent.mkdir(parents=True, exist_ok=True)
    pcm = (song(bpm, root, chords, seconds, seed) * 32767).astype("<i2").tobytes()
    tags = [x for k, v in dict(title=title, artist=artist, album=album, date=year, genre=genre, track=track).items() for x in ("-metadata", f"{k}={v}")]
    codec = {".flac": ["-c:a", "flac"], ".mp3": ["-c:a", "libmp3lame", "-b:a", "192k", "-id3v2_version", "3"], ".opus": ["-c:a", "libopus", "-b:a", "128k"], ".ogg": ["-c:a", "libvorbis", "-q:a", "5"]}[dest.suffix]
    subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-f", "s16le", "-ar", str(RATE), "-ac", "2", "-i", "-", *codec, *tags, str(dest)], input=pcm, check=True)
    im = cover(album, seed)
    if im and track == 1: im.save(dest.parent / "cover.jpg", quality=90)
    if title == "Harbour Lights":
        dest.with_suffix(".lrc").write_text("".join(f"[{int(t // 60):02d}:{t % 60:05.2f}]{line}\n" for t, line in ((8 + i * 5.5, LYRICS[i % len(LYRICS)]) for i in range(36))), "utf-8")
    return f"{file} {dest.stat().st_size // 1024} KB"


if __name__ == "__main__":
    out = pathlib.Path(sys.argv[2])
    with ThreadPoolExecutor(4) as pool:
        for line in pool.map(make, [(sys.argv[1], out, s) for s in SONGS]): print(line)
