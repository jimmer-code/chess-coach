#!/usr/bin/env python3
"""用 render.py 的产物合成教学样张（Pillow，不在 Blender 里跑）。

输入：art/cache/out/<style>/board.png、pieces/*.png、pieces/anchors.json
输出：art/previews/<style>/outer.png、inner.png、small.png
      art/previews/compare.png（三个方向的 outer.png 并排）

局面：意大利开局 r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/3P1N2/PPP2PPP/RNBQK2R w KQkq - 1 5
白方在下。图上的教学标记：
  * 上一步 g8f6 的起止格高亮
  * 黑象 c5 指向 f2 的红色马克笔箭头
  * f2 白兵（被攻击且无保护）的红色光晕
  * 选中 f3 白马后的合法落点小圆点 / 吃子圆环
"""

import argparse
import json
import math
import os

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ART = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(ART, "cache", "out")
PREVIEWS = os.path.join(ART, "previews")
APP_ASSETS = os.path.normpath(
    os.path.join(ART, "..", "app", "src", "main", "assets", "art"))

FEN = "r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/3P1N2/PPP2PPP/RNBQK2R w KQkq - 1 5"
LAST_MOVE = ("g8", "f6")          # 黑马 g8f6，意大利开局第 4 手
SELECTED = "f3"                    # 选中的白马
THREAT = ("c5", "f2")              # 黑象 c5 攻击 f2

STYLES = ["a", "b", "c"]

# 每个方向的界面配色（示意用的 App 外壳）
UI = {
    "a": dict(bg=(244, 239, 230), band=(225, 214, 197), panel=(253, 250, 244),
              ink=(52, 43, 34), sub=(122, 108, 92), accent=(150, 96, 52),
              bubble=(255, 253, 248), btn=(255, 252, 246), btn_ink=(70, 58, 46)),
    "b": dict(bg=(238, 241, 243), band=(214, 221, 226), panel=(250, 252, 253),
              ink=(38, 45, 50), sub=(110, 122, 130), accent=(58, 96, 84),
              bubble=(255, 255, 255), btn=(250, 253, 253), btn_ink=(52, 66, 72)),
    "c": dict(bg=(20, 21, 24), band=(34, 36, 41), panel=(29, 31, 35),
              ink=(233, 233, 236), sub=(140, 143, 150), accent=(198, 158, 86),
              bubble=(36, 38, 43), btn=(40, 43, 48), btn_ink=(226, 227, 231)),
}

FONT_REGULAR = [
    "/Library/Fonts/NotoSansCJKsc-Regular.otf",
    "/System/Library/Fonts/PingFang.ttc",
    "/System/Library/Fonts/Hiragino Sans GB.ttc",
    "/System/Library/Fonts/Supplemental/Arial Unicode.ttf",
    "/System/Library/Fonts/Supplemental/Arial.ttf",
]
FONT_BOLD = [
    "/Library/Fonts/NotoSansCJKsc-Bold.otf",
    "/Library/Fonts/NotoSansCJKsc-Medium.otf",
    "/System/Library/Fonts/PingFang.ttc",
    "/System/Library/Fonts/Hiragino Sans GB.ttc",
    "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
]


# 教学标记的默认配色（T-4 那张样张用的一套）。skin 模式下从 skin.json 读。
DEFAULT_MARKS = {
    "lastMove": (255, 206, 74, 96),
    "legalDot": (28, 28, 30, 105),
    "legalRing": (28, 28, 30, 120),
    "threat": (214, 45, 40, 150),
    "threatGlow": (226, 46, 40, 118),
}


def parse_color(text):
    """'#AARRGGBB' -> (r, g, b, a)"""
    t = text.lstrip("#")
    a = int(t[0:2], 16)
    r = int(t[2:4], 16)
    g = int(t[4:6], 16)
    b = int(t[6:8], 16)
    return (r, g, b, a)


def marks_from_skin(colors):
    """把 skin.json 的 colors 映射成 draw_marks 用的几个标记颜色。"""
    return {
        "lastMove": parse_color(colors["lastMove"]),
        "legalDot": parse_color(colors["legalDot"]),
        "legalRing": parse_color(colors["legalDot"]),
        "threat": parse_color(colors["threat"]),
        "threatGlow": (parse_color(colors["threat"])[:3] +
                       (int(parse_color(colors["threat"])[3] * 0.78),)),
    }


def blend(dst, src, xy):
    """把 RGBA 图层 src 叠到 RGB 画布 dst 的 xy 处，自动裁剪越界部分。"""
    x, y = int(round(xy[0])), int(round(xy[1]))
    w, h = src.size
    sx0, sy0 = max(0, -x), max(0, -y)
    dx0, dy0 = max(0, x), max(0, y)
    w2 = min(w - sx0, dst.width - dx0)
    h2 = min(h - sy0, dst.height - dy0)
    if w2 <= 0 or h2 <= 0:
        return
    crop = src.crop((sx0, sy0, sx0 + w2, sy0 + h2))
    if crop.mode == "RGBA":
        dst.paste(crop, (dx0, dy0), crop.getchannel("A"))
    else:
        dst.paste(crop.convert("RGB"), (dx0, dy0))


def font(size, bold=False):
    for path in (FONT_BOLD if bold else FONT_REGULAR):
        if os.path.exists(path):
            try:
                return ImageFont.truetype(path, size)
            except OSError:
                continue
    return ImageFont.load_default()


# --------------------------------------------------------------------------
# 局面
# --------------------------------------------------------------------------

def parse_fen(fen):
    board = {}
    rows = fen.split()[0].split("/")
    for i, row in enumerate(rows):
        rank = 8 - i
        file_idx = 0
        for ch in row:
            if ch.isdigit():
                file_idx += int(ch)
            else:
                board["abcdefgh"[file_idx] + str(rank)] = ch
                file_idx += 1
    return board


def sq_xy(sq):
    return "abcdefgh".index(sq[0]), int(sq[1])


def knight_targets(board, sq):
    """白马在 f3 的合法落点（只做马步 + 不能吃自己子，够这张图用）。"""
    col, rank = sq_xy(sq)
    out = []
    for dc, dr in ((1, 2), (2, 1), (2, -1), (1, -2),
                   (-1, -2), (-2, -1), (-2, 1), (-1, 2)):
        c, r = col + dc, rank + dr
        if 0 <= c < 8 and 1 <= r <= 8:
            name = "abcdefgh"[c] + str(r)
            p = board.get(name)
            if p is None:
                out.append((name, False))
            elif p.islower():
                out.append((name, True))
    return out


# --------------------------------------------------------------------------
# 画棋子
# --------------------------------------------------------------------------

class Art:
    def __init__(self, root):
        self.root = root
        with open(os.path.join(root, "pieces", "anchors.json")) as f:
            self.meta = json.load(f)
        self.board_img = Image.open(os.path.join(root, "board.png")).convert("RGB")
        self.pieces = {}
        for key in self.meta["pieces"]:
            im = Image.open(os.path.join(root, "pieces", key + ".png")).convert("RGBA")
            self.pieces[key] = im
        self.shadows = {}
        for k in "KQRBNP":
            self.shadows[k] = Image.open(
                os.path.join(root, "pieces", "shadow_%s.png" % k)).convert("RGBA")
        self.marks = DEFAULT_MARKS

    anchor_frac = 0.54          # 底座中心落在格子里的位置（0=上沿，1=下沿）

    def piece_key(self, letter):
        return ("w" if letter.isupper() else "b") + letter.upper()

    def draw_piece(self, canvas, letter, x, y, square, shadow=True):
        """把棋子画进左上角在 (x, y) 的格子。"""
        key = self.piece_key(letter)
        meta = self.meta["pieces"][key]
        draw_w = meta["drawWidthRatio"] * square
        src = self.pieces[key]
        scale = draw_w / src.width
        w = max(1, int(round(src.width * scale)))
        h = max(1, int(round(src.height * scale)))
        ax = meta["anchor"][0] * scale
        ay = meta["anchor"][1] * scale
        left = x + square * 0.5 - ax
        top = y + square * self.anchor_frac - ay

        if shadow:
            sh = self.shadows[letter.upper()].resize((w, h), Image.LANCZOS)
            blend(canvas, sh, (left, top))
        blend(canvas, src.resize((w, h), Image.LANCZOS), (left, top))

    def board_tile(self, size, crop=None):
        im = self.board_img
        if crop:
            im = im.crop(crop)
        return im.resize((size, size), Image.LANCZOS)


class SkinArt:
    """从 app/src/main/assets/art/<skin>/ 读导出好的 WebP + skin.json。

    样张必须完全按 skin.json 的规则画，不许用渲染原图或别的偏移量。
    """

    def __init__(self, skin_dir):
        self.dir = skin_dir
        with open(os.path.join(skin_dir, "skin.json")) as f:
            self.skin = json.load(f)
        spr = self.skin["sprite"]
        self.anchor_frac = spr["anchorYInSquare"]
        self.width_squares = spr["widthSquares"]
        self.meta = {"style": self.skin["skin"]}
        self.marks = marks_from_skin(self.skin["colors"])
        self.board_img = Image.open(
            os.path.join(skin_dir, self.skin["board"]["file"])).convert("RGB")
        self.pieces = {}
        self.shadows = {}
        for key, entry in self.skin["pieces"].items():
            self.pieces[key] = Image.open(
                os.path.join(skin_dir, entry["file"])).convert("RGBA")
            kind = key[1]
            if kind not in self.shadows:
                self.shadows[kind] = Image.open(
                    os.path.join(skin_dir, entry["shadow"])).convert("RGBA")

    def piece_key(self, letter):
        return ("w" if letter.isupper() else "b") + letter.upper()

    def draw_piece(self, canvas, letter, x, y, square, shadow=True):
        key = self.piece_key(letter)
        entry = self.skin["pieces"][key]
        src = self.pieces[key]
        target_w = self.width_squares * square
        scale = target_w / src.width
        w = max(1, int(round(src.width * scale)))
        h = max(1, int(round(src.height * scale)))
        left = x + square * 0.5 - entry["anchorX"] * scale
        top = y + square * self.anchor_frac - entry["anchorY"] * scale
        if shadow:
            sh = self.shadows[key[1]].resize((w, h), Image.LANCZOS)
            blend(canvas, sh, (left, top))
        blend(canvas, src.resize((w, h), Image.LANCZOS), (left, top))

    def board_tile(self, size, crop=None):
        im = self.board_img
        if crop:
            im = im.crop(crop)
        return im.resize((size, size), Image.LANCZOS)


# --------------------------------------------------------------------------
# 教学标记
# --------------------------------------------------------------------------

def scr(sq, x0, y0, square):
    col, rank = sq_xy(sq)
    return (x0 + (col + 0.5) * square, y0 + (8 - rank + 0.5) * square)


def marker_arrow(size, a, b, unit, color=(214, 45, 40), alpha=150, shaft=0.19,
                 head=0.40, head_w=0.29, shrink_a=0.14, shrink_b=0.24):
    """红色马克笔箭头：粗直线 + 三角箭头，超采样后缩回。

    size 是图层边长（像素），unit 是一个棋格的边长（像素）——粗细和箭头
    大小都相对 unit，跟图层多大无关。
    """
    ss = 2
    W = H = int(size * ss)
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    ax, ay = a[0] * ss, a[1] * ss
    bx, by = b[0] * ss, b[1] * ss
    dx, dy = bx - ax, by - ay
    L = math.hypot(dx, dy) or 1.0
    ux, uy = dx / L, dy / L
    sa, sb = shrink_a * unit * ss, shrink_b * unit * ss
    p0 = (ax + ux * sa, ay + uy * sa)
    p1 = (bx - ux * sb, by - uy * sb)
    wd = shaft * unit * ss
    d.line([p0, p1], fill=color + (alpha,), width=int(round(wd)))
    for p in (p0, p1):
        r = wd / 2
        d.ellipse([p[0] - r, p[1] - r, p[0] + r, p[1] + r], fill=color + (alpha,))
    # 箭头
    hl = head * unit * ss
    hw = head_w * unit * ss
    bx2, by2 = p1[0] + ux * hl, p1[1] + uy * hl
    px, py = -uy, ux
    tri = [(bx2, by2),
           (p1[0] + px * hw, p1[1] + py * hw),
           (p1[0] - px * hw, p1[1] - py * hw)]
    d.polygon(tri, fill=color + (alpha,))
    layer = layer.resize((int(size), int(size)), Image.LANCZOS)
    layer = layer.filter(ImageFilter.GaussianBlur(0.6))
    return layer


def radial_glow(size, color=(226, 46, 40), peak=118, steps=26, power=2.2):
    """红色光晕（画在棋子下面，边缘往外淡出）。"""
    ss = 2
    W = int(size * ss)
    layer = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    c = W / 2
    for i in range(steps):
        t = i / steps
        r = c * (1.0 - t * 0.92)
        a = int(peak * (t ** power))
        d.ellipse([c - r, c - r, c + r, c + r], fill=color + (a,))
    return layer.resize((int(size), int(size)), Image.LANCZOS).filter(
        ImageFilter.GaussianBlur(size * 0.02))


def draw_marks(canvas, x0, y0, square, board, marks=None, show_selection=True):
    """上一步高亮 + 选中子合法落点 + 威胁光晕。棋子之前画。"""
    marks = marks or DEFAULT_MARKS
    d = ImageDraw.Draw(canvas, "RGBA")

    # 上一步：起止格
    for sq in LAST_MOVE:
        cx, cy = scr(sq, x0, y0, square)
        d.rectangle([cx - square / 2, cy - square / 2,
                     cx + square / 2, cy + square / 2],
                    fill=marks["lastMove"])

    # 被威胁的 f2：红色光晕
    cx, cy = scr(THREAT[1], x0, y0, square)
    glow = marks["threatGlow"]
    g = radial_glow(square * 1.02, color=glow[:3], peak=glow[3])
    blend(canvas, g, (cx - square * 0.51, cy - square * 0.51))

    if not show_selection:
        return
    # 合法落点
    for sq, capture in knight_targets(board, SELECTED):
        cx, cy = scr(sq, x0, y0, square)
        if capture:
            r = square * 0.47
            w = max(2, int(square * 0.085))
            d.ellipse([cx - r, cy - r, cx + r, cy + r],
                      outline=marks["legalRing"], width=w)
        else:
            r = square * 0.155
            d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=marks["legalDot"])


def draw_threat_arrow(canvas, x0, y0, square):
    a = scr(THREAT[0], x0, y0, square)
    b = scr(THREAT[1], x0, y0, square)
    # 箭头画在图层的棋盘范围内，再贴回去
    w = h = int(round(square * 8))
    layer = marker_arrow(w, (a[0] - x0, a[1] - y0), (b[0] - x0, b[1] - y0))
    blend(canvas, layer, (x0, y0))


# --------------------------------------------------------------------------
# 棋盘 + 棋子的整块合成
# --------------------------------------------------------------------------

def compose_board(art, img, x0, y0, square, board):
    """把棋盘 + 教学标记 + 棋子画到 img 的 (x0, y0) 处。

    棋盘背景被限制在 8x8 的范围里，但棋子是画在整块画布上的，所以后排
    （rank 8）的高子可以越过棋盘上边缘探到界面区域里，和真的 3D 棋盘一样。
    """
    size = int(round(square * 8))
    tile = art.board_tile(size).convert("RGB")
    draw_marks(tile, 0, 0, square, board, art.marks)
    blend(img, tile, (x0, y0))

    # 棋子：按行序，rank 8 → rank 1（远→近），后排高子自然压到前一格
    for rank in range(8, 0, -1):
        for col in range(8):
            sq = "abcdefgh"[col] + str(rank)
            p = board.get(sq)
            if not p:
                continue
            art.draw_piece(img, p, x0 + col * square,
                           y0 + (8 - rank) * square, square)

    # 威胁箭头画在棋子上面
    a = scr(THREAT[0], x0, y0, square)
    b = scr(THREAT[1], x0, y0, square)
    th = (art.marks or DEFAULT_MARKS)["threat"]
    blend(img, marker_arrow(size, (a[0] - x0, a[1] - y0),
                            (b[0] - x0, b[1] - y0), square,
                            color=th[:3], alpha=th[3]), (x0, y0))


# --------------------------------------------------------------------------
# 外屏 / 内屏 / 小图
# --------------------------------------------------------------------------

def render_outer(art, board, ui, out_path):
    W, H = 1168, 1712
    img = Image.new("RGB", (W, H), ui["bg"])
    d = ImageDraw.Draw(img, "RGBA")

    # 顶部：开局名 + 对手
    d.text((44, 20), "意大利开局", font=font(40, True), fill=ui["ink"])
    d.text((44, 72), "第 5 回合 · 你执白 · 对手 Maia-1500", font=font(23),
           fill=ui["sub"])
    d.rounded_rectangle([W - 180, 26, W - 44, 82], radius=12,
                        fill=ui["panel"], outline=ui["sub"] + (90,), width=2)
    d.text((W - 164, 40), "教练 开", font=font(23, True), fill=ui["accent"])

    square = W / 8.0
    board_y = 267
    band_top = int(board_y - 0.95 * square)
    band_bot = int(board_y + 8 * square + 0.26 * square)
    d.rectangle([0, band_top, W, band_bot], fill=ui["band"])
    compose_board(art, img, 0, board_y, square, board)

    # 底部：教练气泡
    bx0, by0, bx1, by1 = 32, band_bot + 16, W - 32, H - 108
    d.rounded_rectangle([bx0, by0, bx1, by1], radius=22, fill=ui["bubble"] + (255,),
                        outline=ui["sub"] + (60,), width=2)
    d.text((bx0 + 26, by0 + 16), "教练", font=font(22, True), fill=ui["accent"])
    lines = [
        "黑象在 c5 盯着你的 f2 —— 那是全盘最软的一格，",
        "现在只有王在保。你的马可以跳 e5 抢回主动。",
    ]
    for i, line in enumerate(lines):
        d.text((bx0 + 26, by0 + 52 + i * 32), line, font=font(24), fill=ui["ink"])

    # 底部按钮
    labels = ["提示", "猜一猜", "悔棋", "更多"]
    bw = (W - 64 - 3 * 14) / 4
    for i, t in enumerate(labels):
        x = 32 + i * (bw + 14)
        y = H - 96
        d.rounded_rectangle([x, y, x + bw, y + 66], radius=18, fill=ui["btn"] + (255,),
                            outline=ui["sub"] + (70,), width=2)
        tw = d.textlength(t, font=font(26, True))
        d.text((x + (bw - tw) / 2, y + 17), t, font=font(26, True),
               fill=ui["btn_ink"])

    img.save(out_path, optimize=True)
    return out_path


def render_inner(art, board, ui, out_path):
    W, H = 2364, 1672
    img = Image.new("RGB", (W, H), ui["bg"])
    d = ImageDraw.Draw(img, "RGBA")

    square = 1424 / 8.0
    board_y = 188
    band_top = int(board_y - 0.95 * square)
    band_bot = int(board_y + 8 * square + 0.26 * square)
    d.rectangle([0, band_top, 1508, band_bot], fill=ui["band"])
    compose_board(art, img, 44, board_y, square, board)

    px = 1540
    pw = W - px - 44
    # 开局地图
    d.rounded_rectangle([px, 48, px + pw, 300], radius=20,
                        fill=ui["panel"] + (255,))
    d.text((px + 28, 70), "开局地图", font=font(26, True), fill=ui["accent"])
    d.text((px + 28, 116), "意大利开局 · 平静的意大利变例", font=font(30, True),
           fill=ui["ink"])
    d.text((px + 28, 162), "1.e4 e5  2.Nf3 Nc6  3.Bc4 Bc5  4.d3 Nf6", font=font(24),
           fill=ui["sub"])
    d.text((px + 28, 206), "白方 52%  ·  黑方 45%  ·  和棋 3%", font=font(24),
           fill=ui["sub"])
    # 进度条
    bar_y = 254
    d.rounded_rectangle([px + 28, bar_y, px + pw - 28, bar_y + 14], radius=7,
                        fill=ui["sub"] + (50,))
    d.rounded_rectangle([px + 28, bar_y, px + 28 + (pw - 56) * 0.52, bar_y + 14],
                        radius=7, fill=ui["accent"] + (255,))

    # 教练讲解
    d.rounded_rectangle([px, 324, px + pw, 980], radius=20,
                        fill=ui["bubble"] + (255,))
    d.text((px + 28, 348), "教练", font=font(24, True), fill=ui["accent"])
    body = [
        "黑象已经盯上 f2——那格现在只有王在保。",
        "",
        "你的马跳 e5 可以抢先吃回一兵，",
        "同时盯住 f7；但他也会吃掉你的马。",
        "",
        "更稳的是先 O-O，把王挪开，再看黑方",
        "怎么处理 c5 的象。",
    ]
    for i, line in enumerate(body):
        d.text((px + 28, 400 + i * 40), line, font=font(27), fill=ui["ink"])

    # 着法列表
    d.rounded_rectangle([px, 1004, px + pw, 1452], radius=20,
                        fill=ui["panel"] + (255,))
    d.text((px + 28, 1026), "着法", font=font(24, True), fill=ui["accent"])
    moves = ["1. e4   e5", "2. Nf3  Nc6", "3. Bc4  Bc5", "4. d3   Nf6", "5. ?"]
    for i, m in enumerate(moves):
        d.text((px + 28, 1076 + i * 44), m, font=font(27), fill=ui["ink"])

    # 按钮
    labels = ["提示", "猜一猜", "悔棋", "更多"]
    bw = (pw - 3 * 14) / 4
    for i, t in enumerate(labels):
        x = px + i * (bw + 14)
        y = 1496
        d.rounded_rectangle([x, y, x + bw, y + 68], radius=18,
                            fill=ui["btn"] + (255,),
                            outline=ui["sub"] + (70,), width=2)
        tw = d.textlength(t, font=font(25, True))
        d.text((x + (bw - tw) / 2, y + 19), t, font=font(25, True),
               fill=ui["btn_ink"])

    d.text((48, 1650), "白方在下 · 教练已开启", font=font(20), fill=ui["sub"])
    img.save(out_path, optimize=True)
    return out_path


def _sprite_extent(art, key, square):
    """返回棋子立绘相对【格子】上下溢出的像素（>0 表示探出格子）。"""
    if isinstance(art, SkinArt):
        entry = art.skin["pieces"][key]
        draw_w = art.width_squares * square
        src = art.pieces[key]
        scale = draw_w / src.width
        above = entry["anchorY"] * scale
        below = (src.height - entry["anchorY"]) * scale
    else:
        meta = art.meta["pieces"][key]
        draw_w = meta["drawWidthRatio"] * square
        src = art.pieces[key]
        scale = draw_w / src.width
        above = meta["anchor"][1] * scale
        below = (src.height - meta["anchor"][1]) * scale
    anchor_px = art.anchor_frac * square
    return (max(0.0, above - anchor_px), max(0.0, below - (square - anchor_px)))


def render_small(art, ui, out_path, square=146):
    """12 个棋子缩到外屏的实际格子大小，检查小尺寸好不好认。"""
    cols, rows = 6, 2
    pad = 24
    cap = 34
    keys_order = ["wK", "wQ", "wR", "wB", "wN", "wP",
                  "bK", "bQ", "bR", "bB", "bN", "bP"]
    ext = [_sprite_extent(art, k, square) for k in keys_order]
    over = int(round(max(e[0] for e in ext))) + 10
    under = int(round(max(e[1] for e in ext))) + 8
    W = cols * square + pad * 2
    top = 58
    y0 = top + over
    row_h = square + under + cap + over
    H = int(top + over + (rows - 1) * row_h + square + under + cap + 10)
    img = Image.new("RGB", (W, H), ui["bg"])
    d = ImageDraw.Draw(img, "RGBA")
    d.text((pad, 14), "外屏实际格子大小 %d px · %s" % (square, art.meta["style"]),
           font=font(22, True), fill=ui["ink"])

    names = {"K": "王", "Q": "后", "R": "车", "B": "象", "N": "马", "P": "兵"}
    cell = art.board_img.width // 8
    for i, key in enumerate(keys_order):
        r, c = divmod(i, cols)
        x = pad + c * square
        y = y0 + r * row_h
        light = (i % 2) == 0
        ox = 0 if light else cell
        tile = art.board_img.crop((ox, 0, ox + cell, cell)).resize(
            (square, square), Image.LANCZOS)
        img.paste(tile, (int(x), int(y)))

        if isinstance(art, SkinArt):
            entry = art.skin["pieces"][key]
            ax_px, ay_px = entry["anchorX"], entry["anchorY"]
            draw_w = art.width_squares * square
        else:
            meta = art.meta["pieces"][key]
            ax_px, ay_px = meta["anchor"][0], meta["anchor"][1]
            draw_w = meta["drawWidthRatio"] * square
        pim = art.pieces[key]
        sc = draw_w / pim.width
        w = max(1, int(round(pim.width * sc)))
        h = max(1, int(round(pim.height * sc)))
        left = x + square * 0.5 - ax_px * sc
        top_px = y + square * art.anchor_frac - ay_px * sc
        blend(img, art.shadows[key[1]].resize((w, h), Image.LANCZOS),
              (left, top_px))
        blend(img, pim.resize((w, h), Image.LANCZOS), (left, top_px))

        d.text((x + 4, y + square + under + 2), "%s%s" % (
            "白" if key[0] == "w" else "黑", names[key[1]]),
            font=font(22, True), fill=ui["ink"])

    img.save(out_path, optimize=True)
    return out_path


def render_compare(paths, out_path):
    ims = [Image.open(p).convert("RGB") for p in paths]
    w = 560
    h = int(round(ims[0].height * w / ims[0].width))
    ims = [im.resize((w, h), Image.LANCZOS) for im in ims]
    gap = 20
    out = Image.new("RGB", (w * len(ims) + gap * (len(ims) + 1), h + gap * 2),
                    (255, 255, 255))
    for i, im in enumerate(ims):
        out.paste(im, (gap + i * (w + gap), gap))
    out.save(out_path, optimize=True)
    return out_path


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--styles", default=",".join(STYLES))
    ap.add_argument("--out", default=PREVIEWS)
    ap.add_argument("--skins", default=None,
                    help="按 skin.json 合成 App 素材样张，逗号分隔，如 wood,dark")
    args = ap.parse_args()

    board = parse_fen(FEN)
    os.makedirs(args.out, exist_ok=True)
    outers = []

    if args.skins:
        for skin in args.skins.split(","):
            skin_dir = os.path.join(APP_ASSETS, skin)
            if not os.path.exists(os.path.join(skin_dir, "skin.json")):
                print("跳过 %s：还没有导出 App 素材（先跑 art/export_app.py）" % skin)
                continue
            art = SkinArt(skin_dir)
            ui = UI["a"] if skin == "wood" else UI["c"]
            d = os.path.join(args.out, skin)
            os.makedirs(d, exist_ok=True)
            outers.append(render_outer(art, board, ui,
                                       os.path.join(d, "outer.png")))
            render_inner(art, board, ui, os.path.join(d, "inner.png"))
            render_small(art, ui, os.path.join(d, "small.png"))
            print("合成 %s 完成 -> %s" % (skin, d))
    else:
        for style in args.styles.split(","):
            root = os.path.join(CACHE, style)
            if not os.path.exists(os.path.join(root, "pieces", "anchors.json")):
                print("跳过 %s：还没有渲染产物（先跑 art/render.py --style %s）"
                      % (style, style))
                continue
            art = Art(root)
            d = os.path.join(args.out, style)
            os.makedirs(d, exist_ok=True)
            outers.append(render_outer(art, board, UI[style],
                                       os.path.join(d, "outer.png")))
            render_inner(art, board, UI[style], os.path.join(d, "inner.png"))
            render_small(art, UI[style], os.path.join(d, "small.png"))
            print("合成 %s 完成 -> %s" % (style, d))

    if len(outers) > 1:
        p = render_compare(outers, os.path.join(args.out, "compare.png"))
        print("对比图 ->", p)

    # wood 和 T-4 原型（art/previews/a）并排，用来确认"就是原型的样子"
    if args.skins and "wood" in args.skins.split(","):
        proto = os.path.join(PREVIEWS, "a", "outer.png")
        wood = os.path.join(args.out, "wood", "outer.png")
        if os.path.exists(proto) and os.path.exists(wood):
            p = render_compare([proto, wood],
                               os.path.join(args.out, "compare-proto.png"))
            print("原型对比图 ->", p)


if __name__ == "__main__":
    main()
