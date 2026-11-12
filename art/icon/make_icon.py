"""生成 App 图标（自适应图标三层）：木质白马 + 胡桃木底色 + 单色剪影。

用法：~/.venvs/main/bin/python art/icon/make_icon.py
输入：app/src/main/assets/art/wood/pieces/wN.webp（Blender 渲染的棋子）
输出：app/src/main/res/drawable-xxxhdpi/ic_launcher_{foreground,background,monochrome}.png
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "app/src/main/assets/art/wood/pieces/wN.webp"
OUT = ROOT / "app/src/main/res/drawable-xxxhdpi"
S = 432                     # 108dp @ xxxhdpi
PIECE_H = 0.54              # 棋子高度占画布比例（启动器遮罩约是中间 72/108 的圆）


def piece_layer(src: Image.Image) -> Image.Image:
    p = src.crop(src.getchannel("A").getbbox())
    h = int(S * PIECE_H)
    w = round(p.width * h / p.height)
    p = p.resize((w, h), Image.LANCZOS)
    layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    layer.alpha_composite(p, ((S - w) // 2, (S - h) // 2 + 4))
    return layer


def background() -> Image.Image:
    # 胡桃木径向渐变（中心亮一点，和 App 的 accent #6F4A2A 同色系）
    inner, outer = (134, 94, 58), (62, 40, 22)
    bg = Image.new("RGB", (S, S), outer)
    d = ImageDraw.Draw(bg)
    steps = 120
    for i in range(steps):
        t = i / (steps - 1)
        r = int(S * 0.75 * (1 - t))
        c = tuple(round(outer[k] + (inner[k] - outer[k]) * t) for k in range(3))
        d.ellipse((S // 2 - r, S // 2 - r - 20, S // 2 + r, S // 2 + r - 20), fill=c)
    return bg.filter(ImageFilter.GaussianBlur(6)).convert("RGBA")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    fg = piece_layer(Image.open(SRC).convert("RGBA"))
    # 棋子下方一圈柔和的影子，让它站在底色上
    shadow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).ellipse((S * 0.36, S * 0.71, S * 0.64, S * 0.79), fill=(0, 0, 0, 120))
    shadow = shadow.filter(ImageFilter.GaussianBlur(10))
    shadow.alpha_composite(fg)
    shadow.save(OUT / "ic_launcher_foreground.png", optimize=True)
    background().save(OUT / "ic_launcher_background.png", optimize=True)
    a = fg.getchannel("A").point(lambda v: 255 if v > 96 else 0)
    mono = Image.new("RGBA", (S, S), (255, 255, 255, 0))
    mono.putalpha(a)
    mono.save(OUT / "ic_launcher_monochrome.png", optimize=True)
    # 预览（圆形遮罩）
    prev = background()
    prev.alpha_composite(shadow)
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).ellipse((S * 18 / 108, S * 18 / 108, S * 90 / 108, S * 90 / 108), fill=255)
    out = Image.new("RGBA", (S, S), (255, 255, 255, 255))
    out.paste(prev, (0, 0), mask)
    out.save(Path(__file__).with_name("preview.png"))


if __name__ == "__main__":
    main()
