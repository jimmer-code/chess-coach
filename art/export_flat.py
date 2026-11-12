#!/usr/bin/env python3
"""平面棋子：把 art/flat/cburnett/*.svg 栅格化成 WebP，写 wood-flat / dark-flat 两份 skin.json。

    DYLD_FALLBACK_LIBRARY_PATH=/opt/homebrew/lib ~/.venvs/main/bin/python art/export_flat.py
"""
import io
import json
import os

import cairosvg
from PIL import Image

ART = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(ART, "flat", "cburnett")
ASSETS = os.path.normpath(os.path.join(ART, "..", "app", "src", "main", "assets", "art"))
SIZE = 256
KEYS = [c + p for c in "wb" for p in "KQRBNP"]


def main():
    out = os.path.join(ASSETS, "flat", "pieces")
    os.makedirs(out, exist_ok=True)
    for key in KEYS:
        png = cairosvg.svg2png(url=os.path.join(SRC, key + ".svg"), output_width=SIZE, output_height=SIZE)
        im = Image.open(io.BytesIO(png)).convert("RGBA")
        im.save(os.path.join(out, key + ".webp"), "WEBP", quality=95, alpha_quality=100, method=6)
    for skin in ("wood", "dark"):
        with open(os.path.join(ASSETS, skin, "skin.json")) as f:
            base = json.load(f)
        spec = {
            "version": 1,
            "skin": skin + "-flat",
            "board": {"file": "/%s/%s" % (skin, base["board"]["file"]), "size": base["board"]["size"]},
            "sprite": {
                "width": SIZE, "height": SIZE,
                "widthSquares": 1.0,
                "anchorYInSquare": 0.5,
                "rowScale": 1.0,
                "elevationDeg": 90.0,
                "distanceSquares": 0,
            },
            "pieces": {k: {"file": "/flat/pieces/%s.webp" % k, "anchorX": SIZE / 2, "anchorY": SIZE / 2,
                           "heightSquares": 0.9} for k in KEYS},
            "colors": base["colors"],
        }
        d = os.path.join(ASSETS, skin + "-flat")
        os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, "skin.json"), "w") as f:
            json.dump(spec, f, indent=2, ensure_ascii=False)
            f.write("\n")
    print("flat pieces + wood-flat / dark-flat skin.json written")


if __name__ == "__main__":
    main()
