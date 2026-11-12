#!/usr/bin/env python3
"""把 Blender 渲染产物导出成 App 直接能用的素材（Pillow，不在 Blender 里跑）。

    python3 art/export_app.py

输入：art/cache/out/{a,c}/   （render.py 的产物；a -> wood，c -> dark）
输出：app/src/main/assets/art/{wood,dark}/
        board.webp
        pieces/{w,b}{K,Q,R,B,N,P}.webp
        pieces/shadow_{K,Q,R,B,N,P}.webp
        skin.json

导出做的事：
  1. 用 12 张棋子图的并集包围盒定裁切框（四周按"格"留固定余量，
     横向多留右侧给投影，纵向多留下面给接触阴影）；
  2. 18 张图统一裁同一块、统一缩放到宽 384 px，对齐关系不变；
  3. 阴影在裁切框边缘做平滑淡出，避免出现硬边；
  4. 按裁切算 anchorX / anchorY / widthSquares / heightSquares；
  5. 棋盘有损 WebP q90，棋子 q92 + alpha_quality 100；
  6. 写 skin.json（字段和绘制规则见 art/README.md「App 素材约定」）。

所有数值都由渲染图实测得到，不写死。
"""

import json
import os

import numpy as np
from PIL import Image

ART = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(ART, "cache", "out")
APP_ASSETS = os.path.normpath(
    os.path.join(ART, "..", "app", "src", "main", "assets", "art"))

# skin 名 -> 用哪个渲染方向
SKINS = {"wood": "a", "dark": "c"}

SPRITE_W = 384
ALPHA_THRESHOLD = 3          # 判定"有内容"的 alpha 阈值
# 裁切余量，单位是格（相对棋子包围盒）
MARGIN = dict(left=0.10, right=0.30, top=0.06, bottom=0.26)
SHADOW_FADE = 0.05           # 阴影在裁切框边缘的淡出宽度（占边长比例）
BOARD_QUALITY = 90
PIECE_QUALITY = 92
ALPHA_QUALITY = 100

# 底座中心落在格子里的位置（0 = 格子上沿，1 = 下沿）。
# 60.5° 仰角下底座椭圆高约 0.6 格，0.62 让它落在中下部又不出格。
ANCHOR_Y_IN_SQUARE = 0.62

PIECE_KEYS = ["wK", "wQ", "wR", "wB", "wN", "wP",
              "bK", "bQ", "bR", "bB", "bN", "bP"]

# 皮肤配色。#AARRGGBB 的是半透明教学标记，要在深浅两种格子上都看得清。
COLORS = {
    "wood": {
        "background": "#F4EFE6",
        "frame": "#6B4F35",
        "frameEdge": "#3E2C1D",
        "coordOnLight": "#7A6248",
        "coordOnDark": "#EFE3CE",
        "tray": "#5A4430",
        "lastMove": "#66F5C24A",
        "selected": "#5A79B8E0",
        "check": "#66E04A3C",
        "legalDot": "#8C1E1A16",
        "threat": "#66D6402F",
        "chance": "#5AC99A2E",
        "hint": "#5A2FA98C",
        "neutral": "#556B5E50",
    },
    "dark": {
        "background": "#141518",
        "frame": "#2A2D33",
        "frameEdge": "#0B0C0E",
        "coordOnLight": "#2A2A2A",
        "coordOnDark": "#C8CBD2",
        "tray": "#1E2126",
        "lastMove": "#66F5C24A",
        "selected": "#5A6EA8FF",
        "check": "#66FF5A55",
        "legalDot": "#66EDEDED",
        "threat": "#66FF6B57",
        "chance": "#5AFFC24A",
        "hint": "#5A4FD6BC",
        "neutral": "#5595A0AC",
    },
}


def alpha_bbox(im):
    a = np.array(im.getchannel("A"))
    ys, xs = np.where(a > ALPHA_THRESHOLD)
    if len(xs) == 0:
        return None
    return int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1


def fade_edges(im, frac=SHADOW_FADE):
    """把 alpha 在四边平滑淡到 0，避免裁切产生硬边。"""
    w, h = im.size
    a = np.array(im.getchannel("A")).astype(np.float32) / 255.0

    def ramp(n):
        i = np.minimum(np.arange(n), n - 1 - np.arange(n)).astype(np.float32)
        t = np.clip(i / max(1.0, n * frac), 0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)

    a *= np.outer(ramp(h), ramp(w))
    out = im.copy()
    out.putalpha(Image.fromarray(np.round(a * 255).astype(np.uint8), "L"))
    return out


def main():
    for skin, style in SKINS.items():
        src = os.path.join(CACHE, style)
        with open(os.path.join(src, "pieces", "anchors.json")) as f:
            meta = json.load(f)
        pps = meta["pxPerSquare"]
        ax0, ay0 = meta["pieces"]["wK"]["anchor"]

        pieces = {k: Image.open(
            os.path.join(src, "pieces", k + ".png")).convert("RGBA")
            for k in PIECE_KEYS}
        shadows = {k: Image.open(
            os.path.join(src, "pieces", "shadow_%s.png" % k)).convert("RGBA")
            for k in "KQRBNP"}

        boxes = [alpha_bbox(im) for im in pieces.values()]
        px0 = min(b[0] for b in boxes)
        py0 = min(b[1] for b in boxes)
        px1 = max(b[2] for b in boxes)
        py1 = max(b[3] for b in boxes)

        w, h = pieces["wK"].size
        x0 = max(0, int(round(px0 - MARGIN["left"] * pps)))
        y0 = max(0, int(round(py0 - MARGIN["top"] * pps)))
        x1 = min(w, int(round(px1 + MARGIN["right"] * pps)))
        y1 = min(h, int(round(py1 + MARGIN["bottom"] * pps)))
        cw, ch = x1 - x0, y1 - y0

        scale = SPRITE_W / cw
        out_w = SPRITE_W
        out_h = int(round(ch * scale))
        anchor_x = (ax0 - x0) * scale
        anchor_y = (ay0 - y0) * scale
        width_squares = cw / pps
        box = (x0, y0, x1, y1)

        dst = os.path.join(APP_ASSETS, skin)
        os.makedirs(os.path.join(dst, "pieces"), exist_ok=True)

        board = Image.open(os.path.join(src, "board.png")).convert("RGB")
        board.save(os.path.join(dst, "board.webp"), "WEBP",
                   quality=BOARD_QUALITY, method=6)

        entry = {}
        heights = {}
        for key in PIECE_KEYS:
            im = pieces[key].crop(box).resize((out_w, out_h), Image.LANCZOS)
            im.save(os.path.join(dst, "pieces", key + ".webp"), "WEBP",
                    quality=PIECE_QUALITY, alpha_quality=ALPHA_QUALITY,
                    method=6)
            bb = alpha_bbox(pieces[key])
            heights[key] = (bb[3] - bb[1]) / pps
            entry[key] = {
                "file": "pieces/%s.webp" % key,
                "shadow": "pieces/shadow_%s.webp" % key[1],
                "anchorX": round(anchor_x, 2),
                "anchorY": round(anchor_y, 2),
                "heightSquares": round(heights[key], 3),
            }

        for kind in "KQRBNP":
            im = shadows[kind].crop(box).resize((out_w, out_h), Image.LANCZOS)
            im = fade_edges(im)
            im.save(os.path.join(dst, "pieces", "shadow_%s.webp" % kind),
                    "WEBP", quality=PIECE_QUALITY,
                    alpha_quality=ALPHA_QUALITY, method=6)

        skin_json = {
            "version": 1,
            "skin": skin,
            "board": {"file": "board.webp", "size": 2048},
            "sprite": {
                "width": out_w,
                "height": out_h,
                "widthSquares": round(width_squares, 4),
                "anchorYInSquare": ANCHOR_Y_IN_SQUARE,
            },
            "pieces": entry,
            "colors": COLORS[skin],
        }
        with open(os.path.join(dst, "skin.json"), "w") as f:
            json.dump(skin_json, f, indent=2, ensure_ascii=False)
            f.write("\n")

        total = sum(os.path.getsize(os.path.join(dp, fn))
                    for dp, _, fns in os.walk(dst) for fn in fns)
        print("%s (方向 %s): 画布 %dx%d, widthSquares %.4f, "
              "anchor (%.1f, %.1f), %.2f MB"
              % (skin, style, out_w, out_h, width_squares,
                 anchor_x, anchor_y, total / 1048576.0))
        for key in PIECE_KEYS:
            print("   %s heightSquares %.3f  baseWidthSquares %.3f"
                  % (key, heights[key],
                     meta["pieces"][key]["baseWidthSquares"]))


if __name__ == "__main__":
    main()
