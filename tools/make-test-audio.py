#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Makes the audio files the engine is tested with, one per format, and manifest.txt for tools/test-engine.sh.

    make-test-audio.py <ffmpeg executable> <output dir> [dir with samples of formats nobody can encode]
"""
import concurrent.futures as cf, math, pathlib, re, struct, subprocess, sys
import numpy as np

ff, out = sys.argv[1], pathlib.Path(sys.argv[2])
rare = pathlib.Path(sys.argv[3]) if len(sys.argv) > 3 else None
out.mkdir(parents=True, exist_ok=True)
SECONDS, TONE = 6, 440


def run(*args):
    r = subprocess.run([ff, "-hide_banner", "-nostdin", "-y", *map(str, args)], capture_output=True, text=True, errors="replace")
    if r.returncode:
        raise RuntimeError(f"{args[-1]}: {r.stderr.strip().splitlines()[-1:]}")
    return r.stderr


def master(rate, name):
    """A steady tone to measure plus noise that never repeats, so that a wrong seek cannot hide."""
    t = np.arange(rate * SECONDS) / rate
    noise = np.random.default_rng(1).normal(0, 1, len(t))
    noise = np.convolve(noise, np.ones(12) / 12, "same")
    left = 0.35 * np.sin(2 * np.pi * TONE * t) + 0.12 * noise
    right = 0.35 * np.sin(2 * np.pi * TONE * t) + 0.12 * np.roll(noise, 999)
    data = (np.stack([left, right], 1).clip(-0.98, 0.98) * 8388607 * 256).astype("<i4")
    raw = out / f"{name}.raw"
    raw.write_bytes(data.tobytes())
    run("-f", "s32le", "-ar", rate, "-ac", 2, "-i", raw, "-c:a", "pcm_s24le", out / name)
    raw.unlink()


def dsf(path):
    """DSD64 in a DSF container: a second order sigma-delta modulator writing 1-bit samples."""
    rate, seconds = 2822400, 3
    x = (0.3 * np.sin(2 * np.pi * TONE * np.arange(rate * seconds) / rate) + 0.05 * np.sin(2 * np.pi * 97.3 * (np.arange(rate * seconds) / rate) ** 2)).tolist()
    bits, a, b = bytearray(len(x)), 0.0, 0.0
    for i, v in enumerate(x):
        y = 1.0 if b >= 0 else -1.0
        a += v - y
        b += a - y
        bits[i] = b >= 0
    packed = np.packbits(np.frombuffer(bytes(bits), np.uint8), bitorder="little").tobytes()
    size = 4096
    packed += b"\x69" * (-len(packed) % size)
    body = b"".join(packed[i:i + size] * 2 for i in range(0, len(packed), size))
    fmt = b"fmt " + struct.pack("<QIIIIIIQII", 52, 1, 0, 2, 2, rate, 1, len(x), size, 0)
    data = b"data" + struct.pack("<Q", 12 + len(body)) + body
    path.write_bytes(b"DSD " + struct.pack("<QQQ", 28, 28 + len(fmt) + len(data), 0) + fmt + data)
    # the same audio as DSDIFF: big endian, most significant bit first, channels alternating byte by byte
    msb = np.packbits(np.frombuffer(bytes(bits), np.uint8)).tobytes()
    chunk = lambda name, b: name + struct.pack(">Q", len(b)) + b + b"\0" * (len(b) % 2)
    prop = b"SND " + chunk(b"FS  ", struct.pack(">I", rate)) + chunk(b"CHNL", struct.pack(">H", 2) + b"SLFTSRGT") + chunk(b"CMPR", b"DSD \x0enot compressed\0")
    form = b"DSD " + chunk(b"FVER", struct.pack(">I", 0x01050000)) + chunk(b"PROP", prop) + chunk(b"DSD ", np.repeat(np.frombuffer(msb, np.uint8), 2).tobytes())
    path.with_suffix(".dff").write_bytes(chunk(b"FRM8", form))
    return len(x) * 1000 / rate


def module(path):
    """A four channel ProTracker module with one looped sine sample: the classic 'M.K.' layout."""
    wave = bytes((int(90 * math.sin(2 * math.pi * i / 32)) & 0xFF) for i in range(64))
    head = b"faceplate test".ljust(20, b"\0")
    samples = b"sine".ljust(22, b"\0") + struct.pack(">HBBHH", 32, 0, 64, 0, 32) + (b"\0" * 22 + struct.pack(">HBBHH", 0, 0, 0, 0, 1)) * 30
    periods = [428, 381, 339, 320, 285, 254, 226, 214]
    rows = b""
    for row in range(64):
        note = periods[row // 4 % 8] if row % 4 == 0 else 0
        rows += (struct.pack(">HBB", note, 0x10 if note else 0, 0) if note else b"\0" * 4) + b"\0" * 12
    path.write_bytes(head + samples + bytes([1, 127]) + bytes(128) + b"M.K." + rows + wave)


# name: extra ffmpeg arguments
FORMATS = {
    "mp3-vbr.mp3": ["-c:a", "libmp3lame", "-q:a", 2], "mp3-cbr.mp3": ["-c:a", "libmp3lame", "-b:a", "192k"], "mp2.mp2": ["-c:a", "mp2"],
    "aac.m4a": ["-c:a", "aac", "-b:a", "192k"], "aac.aac": ["-c:a", "aac", "-b:a", "192k"], "alac.m4a": ["-c:a", "alac"],
    "flac16.flac": ["-c:a", "flac", "-sample_fmt", "s16"], "flac24.flac": ["-c:a", "flac"], "flac.ogg": ["-c:a", "flac", "-f", "ogg"],
    "wav16.wav": ["-c:a", "pcm_s16le"], "wav24.wav": ["-c:a", "pcm_s24le"], "wavfloat.wav": ["-c:a", "pcm_f32le"], "adpcm.wav": ["-c:a", "adpcm_ms"],
    "aiff.aiff": ["-c:a", "pcm_s24be"], "au.au": ["-c:a", "pcm_s16be"], "caf.caf": ["-c:a", "alac"], "w64.w64": ["-c:a", "pcm_s24le"],
    "vorbis.ogg": ["-c:a", "libvorbis", "-q:a", 6], "opus.opus": ["-c:a", "libopus", "-b:a", "160k"], "opus.webm": ["-c:a", "libopus", "-b:a", "160k"],
    "speex.spx": ["-c:a", "libspeex", "-ar", 32000, "-q:a", 10], "wma2.wma": ["-c:a", "wmav2", "-b:a", "192k"], "wma1.wma": ["-c:a", "wmav1", "-b:a", "192k"],
    "wavpack.wv": ["-c:a", "wavpack"], "tta.tta": ["-c:a", "tta"], "ac3.ac3": ["-c:a", "ac3", "-b:a", "448k"], "eac3.eac3": ["-c:a", "eac3", "-b:a", "448k"],
    "dts.dts": ["-c:a", "dca", "-strict", -2, "-b:a", "1411k"], "truehd.thd": ["-c:a", "truehd", "-strict", -2, "-f", "truehd"], "flac.mka": ["-c:a", "flac"],
    "amrnb.amr": ["-c:a", "libopencore_amrnb", "-ar", 8000, "-ac", 1, "-b:a", "12.2k"], "ra.rm": ["-c:a", "real_144", "-ar", 8000, "-ac", 1],
}


def make(item):
    name, args = item
    source = "master44.wav" if name not in ("flac24.flac", "wav24.wav", "opus.opus", "opus.webm") else "master96.wav"
    path = out / name
    try:
        run("-i", out / source, "-metadata", "title=Test tone", "-metadata", "artist=Faceplate", *args, path)
        return f"{name} {SECONDS * 1000} {TONE}"
    except RuntimeError as e:
        return f"# not made: {e}"


def rare_line(path):
    log = run("-i", path, "-vn", "-f", "null", "-")
    h, m, s = re.findall(r"time=(\d+):(\d+):([\d.]+)", log)[-1]
    ms = (int(h) * 3600 + int(m) * 60 + float(s)) * 1000
    # cut off samples promise more in the header than they hold: a minus tells the test to expect that
    return f"{path.name} {'-' if 'partial' in path.name or 'cut' in path.name or 'small' in path.name else ''}{ms:.0f} 0"


with cf.ThreadPoolExecutor(6) as pool:
    list(pool.map(lambda a: master(*a), [(44100, "master44.wav"), (96000, "master96.wav")]))
    dsd = pool.submit(dsf, out / "dsd64.dsf")
    lines = list(pool.map(make, FORMATS.items()))
    # one sine, cut at an odd place into two files
    t = np.arange(44100 * 4) / 44100
    sine = (np.repeat((0.5 * np.sin(2 * np.pi * 1000 * t))[:, None], 2, 1) * 8388607 * 256).astype("<i4")
    for name, part in (("gapless-a", sine[:88321]), ("gapless-b", sine[88321:])):
        (out / name).write_bytes(part.tobytes())
        run("-f", "s32le", "-ar", 44100, "-ac", 2, "-i", out / name, "-c:a", "flac", out / f"{name}.flac")
        (out / name).unlink()
    module(out / "protracker.mod")
    lines += [f"dsd64.dsf {dsd.result():.0f} {TONE}", f"dsd64.dff {dsd.result():.0f} {TONE}", "protracker.mod 7780 0"]
    if rare:
        for p in sorted(rare.iterdir()):
            (out / p.name).write_bytes(p.read_bytes())
        lines += list(pool.map(rare_line, sorted(rare.iterdir())))
(out / "manifest.txt").write_text("\n".join(lines) + "\n", newline="\n")
print("\n".join(lines))
