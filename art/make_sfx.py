#!/usr/bin/env python3
"""生成 App 的音效（Pillow 不用，这里是 numpy + ffmpeg）。

    python3 art/make_sfx.py            # 缺素材就先下载到 art/cache/sfx/

素材全部来自 Kenney（CC0），包名/原文件名/地址记在 art/SOURCES.md。
输出：app/src/main/assets/sfx/*.ogg
      单声道 44100 Hz Ogg Vorbis，峰值 -1 dBFS，首尾静音裁掉。

每个音效是一层或多层源音频按时间叠起来的：
  layers = [(源文件, 起始秒, 增益 dB), ...]
"""

import os
import shutil
import subprocess
import sys
import wave

import numpy as np

ART = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(ART, "cache", "sfx")
OUT = os.path.normpath(
    os.path.join(ART, "..", "app", "src", "main", "assets", "sfx"))
SR = 44100

# Kenney 包（全部 CC0）。下载接口要先换一个带时效的直链。
PACKS = {
    "impact-sounds": "Impact Sounds",
    "interface-sounds": "Interface Sounds",
    "music-jingles": "Music Jingles",
}

IMPACT = "impact-sounds/Audio/"
IFACE = "interface-sounds/Audio/"
PIZZI = "music-jingles/Audio/Pizzicato jingles/"
STEEL = "music-jingles/Audio/Steel jingles/"

# 名字 -> (layers, 说明)
SFX = {
    "move": (
        [(IMPACT + "impactWood_light_000.ogg", 0.000, 0.0)],
        "落子：木头「嗒」一声"),
    "capture": (
        [(IMPACT + "impactWood_heavy_000.ogg", 0.000, 0.0),
         (IMPACT + "impactWood_light_002.ogg", 0.035, -6.0)],
        "吃子：比落子重，带一点碰撞"),
    "castle": (
        [(IMPACT + "impactWood_light_001.ogg", 0.000, 0.0),
         (IMPACT + "impactWood_light_003.ogg", 0.105, -2.0)],
        "王车易位：两声很快的落子"),
    "check": (
        [(IMPACT + "impactWood_medium_000.ogg", 0.000, 0.0),
         (IFACE + "bong_001.ogg", 0.105, -4.0)],
        "将军：落子 + 一个提示音"),
    "promote": (
        [(IMPACT + "impactWood_light_000.ogg", 0.000, 0.0),
         (PIZZI + "jingles_PIZZI15.ogg", 0.070, -3.5)],
        "升变：落子 + 上行小动机"),
    "lift": (
        [(IFACE + "click_001.ogg", 0.000, 0.0)],
        "拿起棋子：很轻的一下"),
    "illegal": (
        [(IFACE + "error_002.ogg", 0.000, 0.0)],
        "走法不合法：轻柔的「不行」"),
    "game_start": (
        [(PIZZI + "jingles_PIZZI08.ogg", 0.000, 0.0)],
        "开局：短促上行"),
    "game_win": (
        [(PIZZI + "jingles_PIZZI02.ogg", 0.000, 0.0)],
        "赢棋：明亮上行"),
    "game_lose": (
        [(STEEL + "jingles_STEEL01.ogg", 0.000, 0.0)],
        "输棋：下行"),
    "game_draw": (
        [(PIZZI + "jingles_PIZZI03.ogg", 0.000, 0.0)],
        "和棋：平稳收束"),
    "notify": (
        [(IFACE + "confirmation_001.ogg", 0.000, 0.0)],
        "教练提示：轻"),
}


def fetch_pack(slug):
    """从 kenney.nl 换一个带时效的直链再下载（CC0）。"""
    import json
    import urllib.request
    uid = ("assets/" + slug).encode().hex()
    req = urllib.request.Request(
        "https://kenney.nl/download-link/" + uid,
        headers={"User-Agent": "Mozilla/5.0", "Referer":
                 "https://kenney.nl/assets/" + slug})
    with urllib.request.urlopen(req, timeout=60) as r:
        url = json.load(r)["url"]
    dst = os.path.join(CACHE, slug + ".zip")
    subprocess.run(["curl", "-sL", "--fail", "-A", "Mozilla/5.0",
                    "-o", dst, url], check=True)
    subprocess.run(["unzip", "-qo", dst, "-d", os.path.join(CACHE, slug)],
                   check=True)
    return os.path.join(CACHE, slug)


def ensure_assets():
    os.makedirs(CACHE, exist_ok=True)
    for slug in PACKS:
        root = os.path.join(CACHE, slug, "Audio")
        if not os.path.isdir(root):
            print("下载 Kenney %s ..." % slug)
            fetch_pack(slug)


def load(path):
    raw = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", path, "-f", "f32le",
         "-ac", "1", "-ar", str(SR), "-"], capture_output=True, check=True).stdout
    return np.frombuffer(raw, dtype=np.float32).astype(np.float64)


def trim(x):
    """裁掉首尾静音，留 1ms 起音、25ms 尾巴。"""
    if len(x) == 0:
        return x
    peak = np.max(np.abs(x)) or 1.0
    idx = np.where(np.abs(x) > peak * 10 ** (-45 / 20.0))[0]
    if len(idx) == 0:
        return x
    a = max(0, idx[0] - int(0.001 * SR))
    b = min(len(x), idx[-1] + int(0.025 * SR))
    return x[a:b]


def mix(layers):
    parts = []
    end = 0
    for name, start, gain_db in layers:
        x = trim(load(os.path.join(CACHE, name)))
        x = x * (10 ** (gain_db / 20.0))
        off = int(round(start * SR))
        end = max(end, off + len(x))
        parts.append((off, x))
    out = np.zeros(end)
    for off, x in parts:
        out[off:off + len(x)] += x
    return out


def shape(x):
    """1.5ms 淡入 + 8ms 淡出，然后峰值归一到 -1 dBFS。"""
    n = len(x)
    fi = min(n, int(0.0015 * SR))
    fo = min(n, int(0.008 * SR))
    if fi:
        x[:fi] *= np.linspace(0, 1, fi) ** 0.6
    if fo:
        x[-fo:] *= np.linspace(1, 0, fo) ** 1.5
    peak = np.max(np.abs(x)) or 1.0
    return x * (10 ** (-1.0 / 20.0) / peak)


def encode(wav, ogg):
    """Ogg Vorbis。优先用 oggenc（libvorbis），没有就退回 ffmpeg 内置编码器。"""
    if shutil.which("oggenc"):
        subprocess.run(["oggenc", "-q", "5", "-o", ogg, wav],
                       check=True, capture_output=True)
        return
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-i", wav, "-c:a", "vorbis",
         "-strict", "-2", "-q:a", "5", ogg], check=True)


def write_wav(path, x):
    pcm = np.clip(x * 32767.0, -32768, 32767).astype("<i2")
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())


def main():
    ensure_assets()
    os.makedirs(OUT, exist_ok=True)
    rows = []
    for name in sorted(SFX):
        layers, desc = SFX[name]
        x = shape(mix(layers))
        wav = os.path.join(OUT, name + ".wav")
        write_wav(wav, x)
        ogg = os.path.join(OUT, name + ".ogg")
        encode(wav, ogg)
        os.remove(wav)
        dur = len(x) / SR
        size = os.path.getsize(ogg)
        peak = peak_of(ogg)
        rows.append((name, dur, size, peak, desc))
        print("%-11s %5.2fs  %6.1f KB  peak %+.1f dBFS  %s"
              % (name, dur, size / 1024.0, peak, desc))
    over = [r for r in rows if r[1] > 2.5 or r[2] > 80 * 1024]
    if over:
        print("!! 超出时长/体积限制:", [r[0] for r in over])
        sys.exit(1)


def peak_of(path):
    raw = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", path, "-f", "f32le", "-ac", "1",
         "-ar", str(SR), "-"], capture_output=True, check=True).stdout
    x = np.frombuffer(raw, dtype=np.float32)
    if len(x) == 0:
        return -999.0
    return 20 * np.log10(max(float(np.max(np.abs(x))), 1e-9))


if __name__ == "__main__":
    main()
