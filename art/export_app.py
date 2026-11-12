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
import math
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
# 裁切余量，单位是格（相对棋子包围盒）。
# 横向/下面留得比棋子本身宽，是为了给接触阴影和右下方向的短投影留空间。
MARGIN = dict(left=0.20, right=0.26, top=0.10, bottom=0.34)

# ---- 阴影 ----
# 渲染出来的投影会一直拖到画布右下角，直接导出去会被裁成硬边；这里用
# 以底座锚点为中心的椭圆径向遮罩把它改造成柔和的接触阴影。
SHADOW_RX = 0.50             # 椭圆横向半径（格），会被画布剩余空间自动收窄
SHADOW_RY = 0.41             # 椭圆纵向半径（格）：55° 下圆形接触阴影看上去是 0.5 × sin55
SHADOW_OX = 0.06             # 椭圆中心往右下偏一点（格）：投影比接触阴影略长
SHADOW_OY = 0.04
SHADOW_FALLOFF = 0.27        # 从最浓到 0 的过渡宽度（格），任务要求 ≥ 0.25
SHADOW_CUT = 6               # alpha 低于这个值直接清零，去掉极淡底色
SHADOW_EDGE = 14             # 阴影非零区离画布四边至少这么多像素（任务要求 12）

BOARD_QUALITY = 90
PIECE_QUALITY = 92
ALPHA_QUALITY = 100

# 底座中心落在格子里的位置（0 = 格子上沿，1 = 下沿，单位是压扁后的行高）。
# 45° 正交下棋盘和棋子是同一个投影，底座中心就该正好在格子中心。
# （35° 透视那版取 0.54，是为了凑俯视棋盘，见 git 历史。）
ANCHOR_Y_IN_SQUARE = 0.5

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
        "coordOnFrame": "#F4EAD6",
        "frameBand": "#5B4129",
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
        # dark 棋盘的"浅格"其实是 #646464 的中灰：白字对比度 5.9，黑字只有 3.6，
        # 所以这里用浅色（T-8 反映浅格上的数字偏暗，就是黑字对比度不够）。
        "coordOnLight": "#E8E4DC",
        "coordOnDark": "#C8CBD2",
        "coordOnFrame": "#E8EBF0",
        "frameBand": "#202329",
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


def contact_shadow(im, anchor_x, anchor_y, pps):
    """把渲染出来的投影改造成以底座为中心的柔和接触阴影。

    * 以锚点为中心的椭圆径向衰减（中心往右下偏一点，让投影略长）；
    * 椭圆半径先按画布剩余空间收窄，保证非零区离四边 ≥ SHADOW_EDGE 像素；
    * 从最浓到 0 的过渡宽度 ≥ SHADOW_FALLOFF 格，不会是几个像素的突变；
    * alpha < SHADOW_CUT 的像素清零，去掉整张图那层极淡底色。
    """
    a = np.array(im.getchannel("A")).astype(np.float32) / 255.0
    h, w = a.shape

    avail_l = (anchor_x - SHADOW_EDGE) / pps
    avail_r = (w - anchor_x - SHADOW_EDGE) / pps
    avail_u = (anchor_y - SHADOW_EDGE) / pps
    avail_d = (h - anchor_y - SHADOW_EDGE) / pps

    ox = min(SHADOW_OX, max(0.0, avail_r - 0.10))
    oy = min(SHADOW_OY, max(0.0, avail_d - 0.10))
    rx = max(0.08, min(SHADOW_RX, avail_l + ox, avail_r - ox))
    ry = max(0.08, min(SHADOW_RY, avail_u + oy, avail_d - oy))
    inner = min(0.35, max(0.0, 1.0 - SHADOW_FALLOFF / ry))

    yy, xx = np.mgrid[0:h, 0:w]
    dx = (xx - anchor_x) / pps - ox
    dy = (yy - anchor_y) / pps - oy
    d = np.sqrt((dx / rx) ** 2 + (dy / ry) ** 2)
    t = np.clip((1.0 - d) / (1.0 - inner), 0.0, 1.0)
    a *= t * t * (3.0 - 2.0 * t)

    a *= 255.0
    a[a < SHADOW_CUT] = 0.0
    a[:SHADOW_EDGE, :] = 0.0
    a[-SHADOW_EDGE:, :] = 0.0
    a[:, :SHADOW_EDGE] = 0.0
    a[:, -SHADOW_EDGE:] = 0.0

    out = im.copy()
    out.putalpha(Image.fromarray(np.round(a).astype(np.uint8), "L"))
    return out, dict(rx=rx, ry=ry, ox=ox, oy=oy, inner=inner)


def main():
    shadow_report = {}
    for skin, style in SKINS.items():
        src = os.path.join(CACHE, style)
        with open(os.path.join(src, "pieces", "anchors.json")) as f:
            meta = json.load(f)
        pps = meta["pxPerSquare"]
        # 棋盘图是俯视渲染的；App 把它竖向压 sin(仰角) 就和正交相机看到的一致。
        row_scale = math.sin(math.radians(meta["camera"]["elevationDeg"]))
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

        pps_out = out_w / width_squares
        for kind in "KQRBNP":
            im = shadows[kind].crop(box).resize((out_w, out_h), Image.LANCZOS)
            im, m = contact_shadow(im, anchor_x, anchor_y, pps_out)
            im.save(os.path.join(dst, "pieces", "shadow_%s.webp" % kind),
                    "WEBP", quality=PIECE_QUALITY,
                    alpha_quality=ALPHA_QUALITY, method=6)
            shadow_report.setdefault(skin, []).append(
                (kind, im, m))

        skin_json = {
            "version": 1,
            "skin": skin,
            "board": {"file": "board.webp", "size": 2048},
            "sprite": {
                "width": out_w,
                "height": out_h,
                "widthSquares": round(width_squares, 4),
                "anchorYInSquare": ANCHOR_Y_IN_SQUARE,
                "rowScale": round(row_scale, 4),
                # App 的整盘投影用这两个数：仰角 + 相机距离（0 = 正交）
                "elevationDeg": meta["camera"]["elevationDeg"],
                "distanceSquares": 0,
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

        print("   阴影：画布 %dx%d，锚点 (%.1f, %.1f)，px/格 %.2f，"
              "画布中心距边 L%.0f R%.0f T%.0f B%.0f"
              % (out_w, out_h, anchor_x, anchor_y, pps_out,
                 anchor_x, out_w - anchor_x, anchor_y, out_h - anchor_y))
        for kind, im, m in shadow_report[skin]:
            al = np.array(im.getchannel("A"))
            ys, xs = np.where(al > 0)
            if len(xs) == 0:
                print("   shadow_%s 全透明 !!" % kind)
                continue
            dl, dr = xs.min(), out_w - 1 - xs.max()
            dt, db = ys.min(), out_h - 1 - ys.max()
            print("   shadow_%s alpha max %3d  非零 bbox (%d,%d)-(%d,%d)  "
                  "离四边 L%d R%d T%d B%d  px  "
                  "(椭圆 rx %.2f ry %.2f 偏移 %.2f,%.2f inner %.2f)"
                  % (kind, al.max(), xs.min(), ys.min(), xs.max(), ys.max(),
                     dl, dr, dt, db, m["rx"], m["ry"], m["ox"], m["oy"],
                     m["inner"]))


if __name__ == "__main__":
    main()
