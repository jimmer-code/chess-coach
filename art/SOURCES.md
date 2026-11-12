# 素材来源与许可

`art/` 用到的全部素材都来自 [Poly Haven](https://polyhaven.com)，许可为
**CC0 1.0 Universal**（公有领域奉献，可商用、可修改、不用署名）。下面仍然逐个
记下来源，方便复核和以后替换。

原始文件不提交到 Git，由 `art/fetch_assets.py` 下载到 `art/cache/`，下载时按
Poly Haven API 返回的 md5 校验。

## 模型

| 用途 | 名字 | 地址 | 许可 | 本地文件 |
|---|---|---|---|---|
| 12 个棋子的模型 | `chess_set` | https://polyhaven.com/a/chess_set | CC0 | `cache/chess_set/`（glTF + 2k 贴图，共 11 个文件） |

棋子材质在方向 A 直接用这套模型自带的 `chess_set_pieces_white/black` 贴图
（diff / arm / nor_gl）。

## 贴图（木纹）

| 用途 | 名字 | 地址 | 许可 | 本地文件 |
|---|---|---|---|---|
| 方向 A 浅色格 | `white_maple_veneer`（枫木） | https://polyhaven.com/a/white_maple_veneer | CC0 | `cache/tex/white_maple_veneer_{diff,rough,nor}_2k.jpg` |
| 方向 A 深色格 | `american_walnut_veneer`（胡桃木） | https://polyhaven.com/a/american_walnut_veneer | CC0 | `cache/tex/american_walnut_veneer_{diff,rough,nor}_2k.jpg` |
| 方向 C 深浅格 | `black_walnut_veneer_01`（黑胡桃，压暗后当哑光深色木） | https://polyhaven.com/a/black_walnut_veneer_01 | CC0 | `cache/tex/black_walnut_veneer_01_{diff,rough,nor}_2k.jpg` |

## HDRI 环境光

| 用途 | 名字 | 地址 | 许可 | 本地文件 |
|---|---|---|---|---|
| 方向 A 暖色棚拍 | `studio_small_09` | https://polyhaven.com/a/studio_small_09 | CC0 | `cache/hdri/studio_small_09_2k.hdr` |
| 方向 B 冷色棚拍 | `studio_kontrast_03` | https://polyhaven.com/a/studio_kontrast_03 | CC0 | `cache/hdri/studio_kontrast_03_2k.hdr` |
| 方向 C 低调暗棚 | `studio_kontrast_01` | https://polyhaven.com/a/studio_kontrast_01 | CC0 | `cache/hdri/studio_kontrast_01_2k.hdr` |

## 试过但没用上的素材

| 名字 | 地址 | 许可 | 为什么没用 |
|---|---|---|---|
| `marble_01` | https://polyhaven.com/a/marble_01 | CC0 | 它是 20cm 长方形米色石材砖贴图，砖缝把图切成约 350×200 px 的小块。去掉砖缝后最大的干净区域铺满 8×8 棋盘只有 128 px/格，放大后糊成一片。方向 B 改用 Blender 节点程序化生成的大理石（见下面「自己生成的」）。 |

## 自己生成的

| 东西 | 说明 |
|---|---|
| 方向 B 的大理石材质 | `art/render.py` 里 `build_marble_material()`，用 Wave + Noise 节点程序化生成矿脉，没有用任何第三方贴图，等同于 CC0。 |
| 棋盘几何、木板 UV 布局、灯光、界面示意图 | 同样由 `art/render.py` / `art/compose.py` 生成。 |

## 字体（只用于预览图的占位文字）

预览图里"意大利开局""教练"等占位文字用的是系统字体（优先
`/Library/Fonts/NotoSansCJKsc-*.otf`），只是示意 App 的排版，**不会**进
App 产物，也不提交到仓库。
