# art/ —— 棋盘和棋子的离线渲染

Chessy 的棋盘和棋子不是运行时画的，而是在 Blender 里离线渲染成图片，App 只负责
把图片贴上去。这里就是那套可以重复运行的脚本，以及给 Jimmy 挑的三个视觉方向
样张。

```
art/
├── build.sh         一条命令跑完全流程
├── fetch_assets.py  下载 Poly Haven 素材到 cache/（带 md5 校验）
├── render.py        Blender Python：渲棋盘 + 12 个棋子 + 6 张接触阴影
├── compose.py       Pillow：合成 outer / inner / small / compare 样张
├── SOURCES.md       素材来源和许可（全部 CC0）
├── previews/        提交到 Git 的样张
└── cache/           下载的素材和渲染原图（.gitignore，不进 Git）
```

## 从零重新生成

前提：

```sh
brew install --cask blender          # 5.3，走代理
python3 -c "import PIL, numpy"       # 系统/venv 里的 Pillow + numpy
```

然后**一条命令**：

```sh
bash art/build.sh
```

它会依次做：下载素材 → 三个方向各跑一次 Blender → 合成样张。只做某个方向：

```sh
bash art/build.sh b
```

也可以手动拆开跑：

```sh
python3 art/fetch_assets.py
/Applications/Blender.app/Contents/MacOS/Blender -b --factory-startup \
    -P art/render.py -- --style a
python3 art/compose.py
```

`render.py` 的其它开关（都在 `--` 后面）：

| 参数 | 作用 |
|---|---|
| `--style a\|b\|c` | 选方向 |
| `--out DIR` | 输出目录，默认 `art/cache/out/<style>` |
| `--board-only` / `--pieces-only` | 只渲棋盘 / 只渲棋子 |
| `--only wN` | 只渲某一个棋子（调试用），此时不写 anchors.json |
| `--preview` | 半分辨率 + 低采样，快速看效果 |
| `--knight-probe --yaws=-75,-100` | 把马转不同角度渲出来，确认马头朝向 |

**实测耗时**（Apple M2 Pro 16GB / macOS，Cycles + Metal GPU + OIDN 降噪，本机）：

| 步骤 | 耗时 |
|---|---|
| 下载素材（首次，约 70MB） | 约 1 分半 |
| 棋盘 2048×2048（160 spp） | 30 秒（A/C）/ 45-105 秒（B，程序化大理石慢） |
| 12 个棋子 + 6 张阴影（512×680，192 spp） | 2-7 分钟（方向 C 最快，B 的 shadow catcher 最慢） |
| 单个方向 | A 5 分 40 秒 / B 8 分 06 秒 / C 2 分 00 秒 |
| `bash art/build.sh` 全流程 | **15 分 53 秒**（real 时间，三个方向 + 合成） |

第一次跑的时候 Blender 要现场编译 Metal kernel，会在第一步多花两三分钟，之后
有缓存就快。想快一点可以把 `SAMPLES_BOARD` / `SAMPLES_PIECE` 调低。

## 产物

`art/cache/out/<style>/`：

```
board.png                 2048×2048，正交俯视的 8×8 格，没有边框和坐标
pieces/{w,b}{K,Q,R,B,N,P}.png   12 张，512×680，透明背景
pieces/shadow_{K,Q,R,B,N,P}.png 6 张，和棋子同框的接触阴影（半透明黑）
pieces/anchors.json       每张图的底座锚点 + 建议绘制宽度
```

`art/previews/`（提交到 Git）：

```
<style>/outer.png   1168×1712   外屏（竖屏）示意
<style>/inner.png   2364×1672   内屏（横屏）示意
<style>/small.png               12 个棋子按外屏真实格子大小（146px）排开
compare.png                     三个方向的 outer.png 并排
```

## 渲染约定（App 侧照着这个摆）

棋盘俯视，棋子立着画，所以**棋子和棋盘不是同一个投影**：棋盘是正交俯视，
棋子是 35° 仰角透视。App 只需要按 `anchors.json` 摆就行。

* **board.png**：正交俯视，8×8 正好铺满整张图，格子边界落在 `k/8 × 2048`
  像素上（pixel 0、256、512 … 2048）。不带边框和坐标，坐标以后 App 自己画。
  格与格之间有约 1 像素的缝，缝下面是一层暗色（方向 C 是黄铜色）底板。
* **pieces/xx.png**：12 张图**共用同一个相机和同一个取景框**，所以只要按同一个
  宽度绘制，棋子之间的大小比例就是真实比例。框宽 1.55 格、相机距离 14 格、
  焦距 325mm（长焦小透视），仰角 35°。
* **anchors.json**：

  | 字段 | 含义 |
  |---|---|
  | `imageWidth` / `imageHeight` | 图片像素尺寸（512×680） |
  | `pxPerSquare` | 在棋子底座那个平面上，一格等于多少像素 |
  | `drawWidthSquares` | **建议绘制宽度**：把整张图按"格宽 × 这个值"来画 |
  | `pieces[].anchor` | `[x, y]` 像素，"棋子底座中心"在这张图里的位置 |
  | `pieces[].baseWidthSquares` / `heightSquares` | 棋子的实际底座宽 / 高度（格），做碰撞、算阴影缩放时用 |

  摆放方式：把图片缩放成 `格宽 × drawWidthSquares` 宽，让
  `anchor` 像素落在格子的中下部（样张里用的是格子中心再往下 `0.04 × 格宽`）。
  `drawWidthSquares` 是用投影反算出来的（底座平面的水平尺度和出图框不完全
  一样，差约 3%，按这个数画才是精确的 1:1）。

* **shadow_xx.png**：同一个相机、同一个框，画的时候和棋子用同一个位置和缩放，
  先画阴影再画棋子。想要"拿起来阴影变大变淡"就整体缩放 + 调 alpha。阴影已经
  按"半透明黑"处理过：最深处 alpha ≈ 0.7，边缘做过模糊。

* **行序**：合成时按 rank 8 → rank 1（远 → 近）画，同一排从左到右。这样后排
  的高子（比如 h8 的车）视觉上会压到前一格，而前排的棋子又能正常挡住它。

* **马的朝向**：12 只马全部朝画面**左上方**（yaw = -100°，马头朝左、略微背对
  观众），黑白一致。选这个是因为在 35° 俯视下侧脸的马轮廓最像马，跟象、后的
  轮廓区分度最大；黑白分成两个方向在相邻格同时出现时会显得乱，所以统一了。

## 三个方向

| | 棋盘 | 棋子 | 光 |
|---|---|---|---|
| **A 经典木质** | 枫木（浅）/ 美国胡桃木（深），木纹沿棋盘连续 | Poly Haven `chess_set` 原套贴图：黄杨木 vs 深色木 | 暖色棚拍，HDRI `studio_small_09` |
| **B 大理石** | 浅米白大理石 / 墨绿大理石，程序化矿脉 | 象牙白 vs 乌木黑，清漆高光 | 冷色硬光棚拍，HDRI `studio_kontrast_03` |
| **C 现代暗色** | 压暗的黑胡桃木，哑光，格缝是黄铜嵌线 | 哑光白 vs 哑光黑 | 低调暗棚 + 侧逆光，HDRI `studio_kontrast_01` |

## 想改参数改哪里

全部集中在 `render.py` 顶部的 `STYLES` 字典里，一个方向一个 key：

```python
STYLES["a"] = {
  "exposure": 0.0,                 # 整体曝光
  "world": dict(hdri=..., strength=..., rot_z=..., tint=...),   # 环境光
  "board": {
     "light": dict(texture=..., rough_tex=..., nor_tex=...,
                   uv=(u0,v0,u1,v1),   # 从贴图的哪块区域取样
                   swap=False,         # True = 木纹转 90°
                   tint=..., rough_mul=...),
     "dark":  {...},
     "seam":  dict(color=..., rough=..., metal=...),   # 格缝/底板
     "gap": 0.0035,               # 格缝宽度（格），2048 下 1 像素 ≈ 0.0039
  },
  "pieces": {"white": {...}, "black": {...}},
  "lights_piece": [...],           # 棋子/阴影用的灯（三个方向都同一套，保证阴影方向一致）
  "lights_board": [...],           # 棋盘用的大面光（要均匀，不能有渐变）
  "knight_yaw": -100.0,            # 马的朝向
}
```

* 换木纹 / 换大理石：改 `board.light/dark` 的 `texture` / `uv` / `tint`。
  木纹的 `uv` 是贴图上的一块矩形，浅色格和深色格各用一块，`swap=True` 会把
  纹理转 90°（真实棋盘就是这么拼的）。
* 方向 B 的大理石是程序化的：`board.light/dark["marble"]` 里的 `base` /
  `vein` / `vein_scale`（每格几条脉）/ `warp`（脉弯多少）/ `ramp`（脉多宽）。
  `base`、`vein`、`accent` 都是 sRGB 0-1。
* 棋子材质：`pieces.white/black`。`raw="white"/"black"` 表示用 `chess_set`
  自带贴图（方向 A）；否则用 `color` + `rough` + `coat` + `nor_tex`。
* 灯：`loc`（格为单位）、`size`、`power`（瓦）、`color`。棋子那组灯决定了阴影
  往哪边倒，改的时候注意三盏灯别互相打架。
* 相机/取景框：文件顶部 `PX_W/PX_H`、`FRAME_W`、`CAM_ELEV`、`CAM_DIST`、
  `BASE_Y_FRAC`。改了以后 `anchors.json` 会自动跟着变，App 不用改代码。
* 阴影深浅：`SHADOW_STRENGTH`（最深处 alpha）、`SHADOW_GAMMA`、`SHADOW_BLUR`。
* 采样数：`SAMPLES_BOARD` / `SAMPLES_PIECE`。调低一半大约快一倍。

界面的排版和占位文字在 `compose.py`：`UI` 是三个方向的外壳配色，
`render_outer()` / `render_inner()` / `render_small()` 分别是三张图。

## 已知的取舍

* 方向 B 的浅色格是用程序化材质而不是照片贴图，原因见 `SOURCES.md`。
* 棋子只有 12 张静态图，没有"被吃掉后放托盘"的侧视或躺倒姿态。
* 棋盘图里没有坐标、没有边框、没有产地水印；坐标由 App 画。
* 接触阴影是黑白的（RGB 全 0），没有颜色；放在任何棋盘上都通用。
