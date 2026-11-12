# art/ —— 棋盘和棋子的离线渲染，以及 App 素材

Chessy 的棋盘和棋子不是运行时画的，而是在 Blender 里离线渲染成图片，App 只负责
把图片贴上去。这里就是那套可以重复运行的脚本、导出的 App 素材，以及验收样张。

**当前状态（T-6 定稿）**：方向 A「经典木质」= 默认皮肤 `wood`，方向 C「现代暗色」
= 深色模式皮肤 `dark`。方向 B（大理石）不做了，脚本和参数还留着，不再渲染。

```
art/
├── build.sh         一条命令跑完：渲染 → 导出 App 素材 → 音效 → 样张
├── fetch_assets.py  下载 Poly Haven 素材到 cache/（带 md5 校验）
├── render.py        Blender Python：渲棋盘 + 12 个棋子 + 6 张接触阴影
├── export_app.py    Pillow：裁切 / 缩放 / WebP / 写 skin.json
├── make_sfx.py      numpy + ffmpeg：从 Kenney 素材切出 App 音效
├── compose.py       Pillow：合成 outer / inner / small / compare 样张
├── SOURCES.md       素材来源和许可（全部 CC0）
├── previews/        提交到 Git 的样张（a|b|c 是 T-4 的历史样张，wood|dark 是当前）
└── cache/           下载的素材和渲染原图（.gitignore，不进 Git）

app/src/main/assets/art/{wood,dark}/   App 直接读的素材 + skin.json
app/src/main/assets/sfx/               12 个音效 + README
```

## 从零重新生成

前提：

```sh
brew install --cask blender          # 5.3，走代理
brew install vorbis-tools            # oggenc，编 Ogg Vorbis 用
python3 -c "import PIL, numpy"       # 系统/venv 里的 Pillow + numpy
```

然后**一条命令**：

```sh
bash art/build.sh
```

它会依次做：下载 Poly Haven 素材 → 渲 A、C 两个方向 → `export_app.py` 生成
`app/src/main/assets/art/{wood,dark}/` → `make_sfx.py` 生成音效 → 合成
`art/previews/{wood,dark}/` 和 `compare.png`。只做一套：

```sh
bash art/build.sh a                 # 只出 wood
```

手动拆开（和 build.sh 等价）：

```sh
python3 art/fetch_assets.py
for s in a c; do
  /Applications/Blender.app/Contents/MacOS/Blender -b --factory-startup \
      -P art/render.py -- --style $s
done
python3 art/export_app.py           # -> app/src/main/assets/art/{wood,dark}/
python3 art/make_sfx.py             # -> app/src/main/assets/sfx/
python3 art/compose.py --skins wood,dark   # -> art/previews/{wood,dark}/
```

只重做样张（素材已经导出过）就只跑最后一条。T-4 那套 a/b/c 样张还能用
`python3 art/compose.py --styles a,b,c` 重新合成。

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
| 下载素材（首次，约 70MB） | 约 1 分半（已有就跳过） |
| 棋盘 2048×2048（160 spp） | 30 秒左右 |
| 12 个棋子 + 12 张阴影（512×800，192 spp） | 约 2 分钟（shadow catcher 占大头） |
| 单个方向（含棋盘以外全部重渲） | 约 2～3 分钟 |
| `python3 art/export_app.py` | 约 1 分钟（WebP 编码） |
| `python3 art/make_sfx.py` | 约 5 秒（首次下载 Kenney 包再 +20 秒） |
| `python3 art/compose.py --skins wood,dark` | 约 6 秒 |
| `bash art/build.sh` 全流程 | **6 分 39 秒**（Metal kernel 已缓存） |

第一次跑的时候 Blender 要现场编译 Metal kernel，会在第一步多花两三分钟，之后
有缓存就快。想快一点可以把 `SAMPLES_BOARD` / `SAMPLES_PIECE` 调低。

## 产物

`art/cache/out/<style>/`（中间产物，不进 Git）：

```
board.png                 2048×2048，正交俯视的 8×8 格，没有边框和坐标
pieces/{w,b}{K,Q,R,B,N,P}.png   12 张，512×800，透明背景
pieces/shadow_{K,Q,R,B,N,P}.png 6 张，和棋子同框的接触阴影（半透明黑）
pieces/anchors.json       每张图的底座锚点 + 建议绘制宽度
```

`app/src/main/assets/art/<skin>/`（进 APK）：

```
board.webp                     2048×2048 有损 WebP q90
pieces/{w,b}{K,Q,R,B,N,P}.webp 12 张，384×516，带 alpha 的 WebP q92
pieces/shadow_{K,Q,R,B,N,P}.webp 6 张，同画布同对齐
skin.json                      见下面「App 素材约定」
```

`art/previews/`（提交到 Git）：

```
wood|dark/outer.png   1168×1712   外屏（竖屏）示意
wood|dark/inner.png   2364×1672   内屏（横屏）示意
wood|dark/small.png               12 个棋子按外屏真实格子大小（146px）排开
compare.png                       wood 和 dark 的 outer.png 并排
a|b|c/                            T-4 的历史样张，保留不删
```

## 渲染约定

**0.4.1 起整盘是同一个投影：55° 仰角正交**（0.4.0 是 45°，后排挡得太多）。 棋盘照旧俯视渲染，App 把它竖向
压 `rowScale = sin55° ≈ 0.819`——正交投影下斜着看一个平面就是这么一个仿射压缩，
和真的斜着拍一模一样（除了高光）。棋子用同一个 55° **正交**相机渲染，底座中心正好
落在压扁后的格子中心，所以棋子、棋盘、箭头和高亮是一个视角，点哪儿就是哪儿。
（之前是"俯视棋盘 + 35° 透视棋子"混在一起，棋子看着是站着、格子看着是平的，点格子
和箭头都别扭。35° 那版的渲染留在 `art/cache/out/{a,c}_e35/`。）App 侧只看 `skin.json`。

* **board.png**：正交俯视，8×8 正好铺满整张图，格子边界落在 `k/8 × 2048`
  像素上（pixel 0、256、512 … 2048）。不带边框和坐标，坐标以后 App 自己画。
  格与格之间有约 1 像素的缝，缝下面是一层暗色（方向 C 是黄铜色）底板。
* **pieces/xx.png**：12 张图**共用同一个相机和同一个取景框**，所以只要按同一个
  宽度绘制，棋子之间的大小比例就是真实比例。框宽 1.55 格、正交、仰角 55°。
  渲染画布是 512×800，底座下面留出接触阴影的空间。
* **anchors.json**：

  | 字段 | 含义 |
  |---|---|
  | `imageWidth` / `imageHeight` | 图片像素尺寸（512×800） |
  | `pxPerSquare` | 在棋子底座那个平面上，一格等于多少像素 |
  | `drawWidthSquares` | **建议绘制宽度**：把整张图按"格宽 × 这个值"来画 |
  | `pieces[].anchor` | `[x, y]` 像素，"棋子底座中心"在这张图里的位置 |
  | `pieces[].baseWidthSquares` / `heightSquares` | 棋子的实际底座宽 / 高度（格），做碰撞、算阴影缩放时用 |

  摆放方式：把图片缩放成 `格宽 × drawWidthSquares` 宽，让
  `anchor` 像素落在格子的中下部（见下面「App 素材约定」）。
  `drawWidthSquares` 是用投影反算出来的（底座平面的水平尺度和出图框不完全
  一样，差约 3%，按这个数画才是精确的 1:1）。

* **shadow_xx.png**：同一个相机、同一个框，画的时候和棋子用同一个位置和缩放，
  先画阴影再画棋子。想要"拿起来阴影变大变淡"就整体缩放 + 调 alpha。
  导出时会把它改造成**接触阴影**（`export_app.py` 的 `contact_shadow()`）：
  以底座锚点为中心的椭圆径向衰减（中心往右下偏一点，投影比接触阴影略长），
  半径 0.50×0.40 格，从最浓到 0 的过渡 0.27 格；非零区离画布四边至少 40 像素，
  alpha < 6 的像素一律清零。所以它叠在棋盘外的浅色背景上不会露出方块或灰框。

* **行序**：合成时按 rank 8 → rank 1（远 → 近）画，同一排从左到右。这样后排
  的高子（比如 h8 的车）视觉上会压到前一格，而前排的棋子又能正常挡住它。

* **马的朝向**：12 只马全部朝画面**左上方**（马头朝左、略微背对观众），黑白
  一致。选这个是因为侧脸的马轮廓最像马，跟象、后的轮廓区分度最大；黑白分成两个
  方向在相邻格同时出现时会显得乱，所以统一了。
  实现上白马 `knight_yaw = -100°`，黑马 `+180°`：`chess_set` 里黑马是白马的
  180° 版本，不加这个偏移两只马会朝着相反方向（T-6 自查时发现的）。

## App 素材约定

T-8 的棋盘组件严格按这一节实现。素材在 `app/src/main/assets/art/<skin>/`，
皮肤名 `wood`（默认，跟随亮色）和 `dark`（深色模式）。

```
board.webp                     2048×2048，有损 WebP q90，8×8 格，白方视角
                               （a8 在左上），不带边框和坐标；格线严格对齐 1/8
pieces/{w,b}{K,Q,R,B,N,P}.webp 12 张，所有棋子同一画布尺寸，宽 384px，
                               带 alpha 的 WebP（quality 92、alpha_quality 100）
pieces/shadow_{K,Q,R,B,N,P}.webp 6 张，和对应棋子同画布、同对齐（黑白共用）
skin.json
```

`skin.json` 的格式（字段名、单位不能改）：

```json
{
  "version": 1,
  "skin": "wood",
  "board": { "file": "board.webp", "size": 2048 },
  "sprite": {
    "width": 384, "height": 516,
    "widthSquares": 1.2382,
    "anchorYInSquare": 0.5,
    "rowScale": 0.8192,
    "elevationDeg": 55.0,
    "distanceSquares": 0
  },
  "pieces": {
    "wK": { "file": "pieces/wK.webp", "shadow": "pieces/shadow_K.webp",
            "anchorX": 191.5, "anchorY": 332.4, "heightSquares": 1.253 }
  },
  "colors": {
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
    "neutral": "#556B5E50"
  }
}
```

含义：

* `elevationDeg` / `distanceSquares`：App 整盘投影的相机（仰角、到棋盘中心几格；0 = 正交）。
  平面皮肤（`wood-flat` / `dark-flat`，见 `art/flat/README.md`）是 90° 俯视。
* `pieces` 里 12 个键 `wK`…`bP` 都要有。
* **绘制规则**：把棋子图缩放到宽 = `sprite.widthSquares × 格宽`（所有棋子同一
  缩放，大小比例保持真实）；再平移，使图上的 (`anchorX`, `anchorY`) 像素
  （底座中心）落在（格子中心 x，格子上沿 + `anchorYInSquare × 格宽`）。
  阴影图用**完全相同**的变换先画。按行从远到近画（白方视角时先画第 8 行），
  后排高棋子自然压住前一格。
* `heightSquares`：该棋子按上述规则画出来实际的**可见高度**（从底座最低点到
  最高点，单位格宽），用来自查和给棋盘组件算拿起时的上浮量。
* `colors`：和这套皮肤协调的颜色，棋盘组件画框、坐标、教学标记时用。
  `background` 是棋盘外的界面底色，`frame` / `frameEdge` 是棋盘边框，`tray`
  是被吃子托盘。
  `coordOnFrame` / `frameBand` 是**画在棋盘外框上**的坐标字色和那条外框带的底色
  （T-8 改：坐标从格子里挪到外框上，一眼读出 a～h、1～8）；`coordOnLight` /
  `coordOnDark` 仍然保留，给需要把坐标画在格子里的场景用。
  教学标记是"教练用半透明马克笔在棋盘上画"的感觉：`threat` 红、`chance` 金、
  `hint` 蓝绿、`neutral` 灰；`lastMove` 上一步起止格、`selected` 选中格、
  `check` 被将军的王格、`legalDot` 合法落点小点。要在这套棋盘的深浅两种格子上
  都看得清，又不刺眼。
  注意 `coordOnLight` 指的是"画在浅格上的颜色"，不一定就是深色：dark 皮肤的
  "浅格"其实是 #656565 的中灰，白字对比度 4.6 比黑字 3.6 好，所以 dark 的
  `coordOnLight` 是浅色的。
* 颜色都是 `#AARRGGBB`（教学标记）或 `#RRGGBB`（实色）。
* 体积：每套皮肤 ≤ 3 MB（实测 wood 0.38 MB / dark 0.39 MB），两套加音效
  合计 0.90 MB。

坐标色的实测对比度（背景分别是导出的 board.webp 上浅格/深格的平均色，
外框那两项按 `frameBand` 算）：

| | 浅格 | 深格 | 外框 |
|---|---|---|---|
| wood | 4.27 | 3.67 | **7.88** |
| dark | 4.56 | 9.63 | **13.17** |

当前数值（`export_app.py` 从渲染图实测，不是写死的）：

| | wood | dark |
|---|---|---|
| 画布 | 384×516 | 384×516 |
| `widthSquares` | 1.2382 | 1.2382 |
| `anchorYInSquare` | 0.5 | 0.5 |
| `rowScale` | 0.8192 | 0.8192 |
| 王 `heightSquares` | 1.253 | 1.253 |

## 两套皮肤（+ 归档的方向 B）

| | 棋盘 | 棋子 | 光 |
|---|---|---|---|
| **A 经典木质 → `wood`** | 枫木（浅）/ 美国胡桃木（深），木纹沿棋盘连续 | Poly Haven `chess_set` 原套贴图：黄杨木 vs 深色木 | 暖色棚拍，HDRI `studio_small_09` |
| **C 现代暗色 → `dark`** | 压暗的黑胡桃木，哑光，格缝是黄铜嵌线 | 哑光白 vs 哑光黑 | 低调暗棚 + 侧逆光，HDRI `studio_kontrast_01` |
| ~~B 大理石~~（不做） | 浅米白 / 墨绿大理石，程序化矿脉 | 象牙白 vs 乌木黑 | 冷色硬光棚拍 |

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
  "lights_piece": [...],           # 棋子/阴影用的灯（两套皮肤都同一套，保证阴影方向一致）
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
* 相机/取景框：文件顶部 `PX_W/PX_H`（512×800）、`FRAME_W`（1.55）、
  `CAM_ELEV`（55°，正交）、`CAM_DIST`（14）、`BASE_Y_FRAC`（0.755）。
  这一组就是 T-4 原型的取景（换 PX_H 是为了在底座下面给阴影留空间，
  `BASE_Y_FRAC` 相应调到让瞄准点仍是 0.754 格，见文件里的注释）。抬高
  `CAM_ELEV` 棋子会变矮、变"俯视"；改了以后 `anchors.json` 和导出结果都会
  自动跟着变，App 不用改代码。
* 阴影深浅：`SHADOW_STRENGTH`（最深处 alpha）、`SHADOW_GAMMA`、`SHADOW_BLUR`。
* 采样数：`SAMPLES_BOARD` / `SAMPLES_PIECE`。调低一半大约快一倍。

* 导出参数在 `export_app.py` 顶部：`SPRITE_W`（384）、`MARGIN`（裁切余量，
  单位格）、`ANCHOR_Y_IN_SQUARE`（0.5）、`SHADOW_*`（接触阴影的椭圆半径、
  偏移、过渡宽度、离边最小像素）、`PIECE_QUALITY` / `BOARD_QUALITY`、
  `COLORS`（两套皮肤的颜色，改配色只改这里）。
* 音效在 `make_sfx.py` 的 `SFX` 表里：每项是 `[(源文件, 起始秒, 增益 dB)]`
  加一句说明，换音色改这里。

界面的排版和占位文字在 `compose.py`：`UI` 是两套皮肤的外壳配色，
`render_outer()` / `render_inner()` / `render_small()` 分别是三张图。

## 已知的取舍

* 方向 B 的浅色格是用程序化材质而不是照片贴图，原因见 `SOURCES.md`。
* 阴影是被"改造"过的：渲染出来的投影本来一直拖到画布右下角，导出时用椭圆径向
  遮罩压成以底座为中心的接触阴影，所以只保留向右下的一小段，不会出现硬边。
* 棋子只有 12 张静态图，没有"被吃掉后放托盘"的侧视或躺倒姿态。
* 棋盘图里没有坐标、没有边框、没有产地水印；坐标由 App 画。
* 接触阴影是黑白的（RGB 全 0），没有颜色；放在任何棋盘上都通用。
* 55° 下后排的高子会挡住前一格一点（c5/c4 两个象会叠在一起），这是原型的样子，
  用户要的就是这个立体感。
* 每张棋子图 384×516 解码后约 0.89 MB，12 张同时在场约 10.7 MB。棋盘组件如果要
  省内存，`BitmapFactory.Options.inSampleSize` 降到一半（192 宽）画质也够。
