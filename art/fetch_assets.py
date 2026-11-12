#!/usr/bin/env python3
"""把 art/ 需要的 Poly Haven 素材下载到 art/cache/（不进 Git）。

    python3 art/fetch_assets.py            # 缺什么下什么
    python3 art/fetch_assets.py --force    # 全部重下

所有素材都是 Poly Haven 的 CC0。每个文件都按 API 给的 md5 校验，
对不上直接报错退出。清单见 art/SOURCES.md。
"""

import argparse
import hashlib
import json
import os
import subprocess
import sys
import urllib.request

ART = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(ART, "cache")

# chess_set：glTF + 2k 贴图
CHESS_SET = "chess_set"
CHESS_SET_RES = "2k"

# texture id -> 要下载的贴图通道
TEXTURES = {
    "white_maple_veneer": ["diff", "rough", "nor"],
    "american_walnut_veneer": ["diff", "rough", "nor"],
    "black_walnut_veneer_01": ["diff", "rough", "nor"],
}
TEXTURE_MAPS = {"diff": "Diffuse", "rough": "Rough", "nor": "nor_gl"}
TEXTURE_RES = "2k"

# HDRI id -> 用哪个分辨率
HDRIS = [
    "studio_small_09",
    "studio_kontrast_03",
    "studio_kontrast_01",
]
HDRI_RES = "2k"

UA = {"User-Agent": "Mozilla/5.0 (chess-coach art fetch)"}


def api(path):
    req = urllib.request.Request("https://api.polyhaven.com" + path, headers=UA)
    with urllib.request.urlopen(req, timeout=90) as r:
        return json.load(r)


def download(url, path, size, md5):
    if os.path.exists(path) and os.path.getsize(path) == size:
        return False
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".part"
    subprocess.run(["curl", "-sL", "--fail", "-A", UA["User-Agent"],
                    "--max-time", "600", "-o", tmp, url], check=True)
    got = os.path.getsize(tmp)
    if got != size:
        os.remove(tmp)
        sys.exit("%s 大小不对：%d != %d" % (path, got, size))
    with open(tmp, "rb") as f:
        digest = hashlib.md5(f.read()).hexdigest()
    if digest != md5:
        os.remove(tmp)
        sys.exit("%s md5 不对：%s != %s" % (path, digest, md5))
    os.replace(tmp, path)
    return True


def fetch_chess_set(force):
    root = os.path.join(CACHE, CHESS_SET)
    files = api("/files/" + CHESS_SET)
    entry = files["gltf"][CHESS_SET_RES]["gltf"]
    files = dict(entry["include"])
    files[CHESS_SET + "_" + CHESS_SET_RES + ".gltf"] = entry
    total = 0
    for name, info in sorted(files.items()):
        path = os.path.join(root, name)
        if force and os.path.exists(path):
            os.remove(path)
        if download(info["url"], path, info["size"], info["md5"]):
            print("  chess_set:", name)
            total += 1
    return total


def fetch_textures(force):
    total = 0
    for asset, maps in TEXTURES.items():
        files = api("/files/" + asset)
        for short in maps:
            info = files[TEXTURE_MAPS[short]][TEXTURE_RES]
            fmt = info.get("jpg") or info.get("png")
            ext = "jpg" if info.get("jpg") else "png"
            name = "%s_%s_%s.%s" % (asset, short, TEXTURE_RES, ext)
            path = os.path.join(CACHE, "tex", name)
            if force and os.path.exists(path):
                os.remove(path)
            if download(fmt["url"], path, fmt["size"], fmt["md5"]):
                print("  texture:", name)
                total += 1
    return total


def fetch_hdris(force):
    total = 0
    for asset in HDRIS:
        files = api("/files/" + asset)
        info = files["hdri"][HDRI_RES]["hdr"]
        name = "%s_%s.hdr" % (asset, HDRI_RES)
        path = os.path.join(CACHE, "hdri", name)
        if force and os.path.exists(path):
            os.remove(path)
        if download(info["url"], path, info["size"], info["md5"]):
            print("  hdri:", name)
            total += 1
    return total


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args()
    os.makedirs(CACHE, exist_ok=True)
    print("chess_set ...")
    n = fetch_chess_set(args.force)
    print("textures ...")
    n += fetch_textures(args.force)
    print("hdris ...")
    n += fetch_hdris(args.force)
    print("完成，新下载 %d 个文件到 %s" % (n, CACHE))


if __name__ == "__main__":
    main()
