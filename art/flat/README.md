# 平面棋子（设置里"棋盘样式：平面"）

`cburnett/*.svg`：Colin M.L. Burnett 的经典 2D 棋子（lichess 默认那套），
从 lichess-org/lila 的 `public/piece/cburnett/` 拿的原文件，许可证 **GPLv2+**
（和本项目的 AGPL-3.0 兼容）。

`python art/export_flat.py`（需要 cairosvg：`uv pip install --python ~/.venvs/main/bin/python cairosvg`，
macOS 上要 `DYLD_FALLBACK_LIBRARY_PATH=/opt/homebrew/lib`）导出：

```
app/src/main/assets/art/flat/pieces/{w,b}{K,Q,R,B,N,P}.webp   256×256，带 alpha
app/src/main/assets/art/wood-flat/skin.json    棋盘用 wood/board.webp，俯视、正交
app/src/main/assets/art/dark-flat/skin.json    棋盘用 dark/board.webp
```

skin.json 里以 `/` 开头的路径是相对 `assets/art/` 的（两套平面皮肤共用棋子和对应立体皮肤的棋盘图）。
