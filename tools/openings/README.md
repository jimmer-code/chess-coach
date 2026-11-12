# `:openings` 数据生成

这个目录生成 `:openings` 模块的两个运行时资源：

- `openings/src/main/resources/openings/openings.json`：已命名局面（Lichess 数据 + 中文名）
- `openings/src/main/resources/openings/ideas.json`：80 张新手思路卡

运行时只读这两个 JSON，不需要 Python。生成过程是开发期工具。

## 数据来源

- 开局名称、ECO、着法线路：[lichess-org/chess-openings](https://github.com/lichess-org/chess-openings)，
  锁定 commit `3ba6b20d31b2e6125cb0e6a2e792f400717d9d39`（2026-11-05），许可 CC0-1.0。
  原始文件是 `a.tsv`～`e.tsv`，共 3865 行。
- 中文译名依据：中文维基百科“国际象棋开局”相关条目、国内通行译名（任务书给的译名优先）。
  英文思路参考：英文维基百科对应条目、Lichess 开局资料。每张卡的 `sources` 里都有链接。

## 重新生成

```bash
# 首次：创建虚拟环境并安装 python-chess（只用于生成，不进入 App）
python3 -m venv tools/openings/.venv
tools/openings/.venv/bin/pip install python-chess==1.999   # PyPI 上的最新版号就是 1.999

# 生成（缺 cache/*.tsv 时按 commit 从 GitHub 下载，走环境变量里的代理）
tools/openings/.venv/bin/python tools/openings/build.py

# 只校验 + 打印统计，不写文件
tools/openings/.venv/bin/python tools/openings/build.py --check
```

输出是确定的：`positions` 按局面键排序，`families` 按 id 排序，`names` 按局面键顺序生成。
同一 commit 重复运行得到逐字节相同的文件。

生成脚本会校验：

- 每一条 PGN 都能走完，路径上每一步的局面键都能算出来；
- 思路卡的名字都能在 Lichess 数据里找到；
- 思路卡里写的每条具体着法在该局面下合法（`python-chess` 走一遍）；
- 每张卡 `summary` 20～40 字、2～3 条思路、最多 2 个陷阱、至少 1 个来源；
- 打印中文名覆盖率（大类 / 全部变例片段）和资源体积。

## 输出结构

`openings.json`（约 1.05MB）：

```jsonc
{
  "version": 1,
  "source": { "repo": "...", "commit": "...", "license": "CC0-1.0" },
  // 大类 id -> 中英文名
  "families": [{ "id": "sicilian-defense", "en": "Sicilian Defense", "zh": "西西里防御" }],
  // 名字表（同一名字只出现一次）
  "names": [{ "eco": "B90", "en": "...", "zh": "...", "fam": "sicilian-defense", "var": "纳伊多夫变例" }],
  // 局面键 -> [名字下标, 走到这个局面的 UCI 着法序列]
  "positions": [["r1bqkb1r/... w KQkq -", 1234, "e2e4 e7e5 ..."]]
}
```

`var` 为 `null` 表示名字只有大类（例如 `Italian Game`）。

`ideas.json`（约 45KB）：`cards` 数组（key、名字、ECO、summary、ideas、traps、sources）和
`familyCards`（大类 id -> 回退用的思路卡 key）。

## 局面键与去重规则

- 局面键就是 `python-chess` 的 `board.epd()`，也就是 FEN 前四段；吃过路兵格只在确实能吃过路兵时才写。
  与 `_common.md` 的定义一致。
- 同一个开局名字可能有多条线路，而不同线路往往走到**不同的终局面**（Lichess README：每个名字有一条唯一的最短线路，
  必要时补一个区分着法）。所以资源里收录**每一行 PGN 的终局面**：3865 行 → 3865 个局面键。
  名字表仍然每个名字只存一次（3177 个），多个局面可以指向同一个名字下标；ECO 取该名字最短线路那一行。
- 一个局面对应多个名字时（本 commit 实际 0 处），按优先级挑一个：**有思路卡**优先 → **线路更短** → 名字字典序。
  规则写在 `build.py` 里并会打印冲突数量。
- 名字的最短线路只用于取 ECO、定位思路卡（思路卡的 `key` 用最短线路的终局面）。

## 中文名

`zh_names.tsv` 是“英文片段 → 中文”的对照表，三列：`english`、`chinese`、`note`（备注，写依据或“无通用译名”）。

- Lichess 的名字结构是 `大类: 变例, 子变例`。脚本按冒号拆出大类，按逗号拆出变例片段，逐段查表，再用
  `：` 和 `，` 拼回去，例如 `Italian Game: Two Knights Defense, Fried Liver Attack`
  → `意大利开局：双马防御，炸肝攻击`。
- 大类 149 个、变例片段 2113 个（T-13 之后）**全部有译名**，不再有半中半英的名字。
- 术语统一（T-13 定）：Variation 变例、Attack 攻击、Gambit 弃兵、Defense 防御、System 体系、
  Line 着法（Main Line 主线、Sideline 支线）、Accepted 接受、Declined 拒绝、Deferred 延迟（中文前置）。
  完整对照表写在 `zh_names.tsv` 的「变例片段（T-13）」一节开头。
- 纯着法片段保留着法原样，只翻文字部分：`4. Bg5`、`a6`、`…a6 支线`、`含 Bc5`。
- 人名按新华社译名表风格音译，有通行译名的用通行译名（Alekhine 阿廖欣、Tarrasch 塔拉施、
  Rubinstein 鲁宾斯坦、Petrosian 彼得罗相），同一个人名在全表统一。
  网络梗和冷门绰号意译（Aged Gibbon 老长臂猿、Monkey's Bum 猴子屁股），备注列写「意译」。
- `zh_names.tsv` 的备注列记录每条的依据（人名/地名/意译/着法）。
- 一致性用 `check_terms.py` 自动检查（术语、同名异译、残留英文）；`missing_segments.py` 列出缺译名片段。

## 80 张思路卡是怎么选的

目标读者是 1000～1600 分的业余棋手。挑选标准：

1. **出现频率**：这个分段里最常遇到的体系和变例（意大利、西班牙、西西里、法兰西、卡罗-康、斯堪的纳维亚、
   后翼弃兵、斯拉夫、古印度、尼姆佐维奇、英国式、荷兰、皮尔茨等）。
2. **层级搭配**：每个大类先有自己的卡，再补 1～2 个最常遇到的主变；同一大类最多 3 张，避免刷屏。
3. **新手必须知道的陷阱**：炸肝攻击、学者杀（早出后）、Stafford Gambit、Englund Gambit、万圣节弃兵、
   王翼弃兵的 `Bxf7+`、凯列斯攻击。陷阱卡都写了具体着法，并由脚本验证合法性。
4. **能讲清楚**：只写有把握的通用思路（中心、出子、王的安全），拿不准的具体变化不写。
   内容以概念为主，不背长变化。

清单（ECO / 中文名 / Lichess 英文名）：

| # | ECO | 中文名 | Lichess 英文名 |
|---|---|---|---|
| 1 | C50 | 意大利开局 | `Italian Game` |
| 2 | C50 | 意大利开局：平静着法 | `Italian Game: Giuoco Piano` |
| 3 | C51 | 意大利开局：埃文斯弃兵 | `Italian Game: Evans Gambit` |
| 4 | C55 | 意大利开局：双马防御 | `Italian Game: Two Knights Defense` |
| 5 | C57 | 意大利开局：双马防御，炸肝攻击 | `Italian Game: Two Knights Defense, Fried Liver Attack` |
| 6 | C57 | 意大利开局：双马防御，特拉克斯勒反击 | `Italian Game: Two Knights Defense, Traxler Counterattack` |
| 7 | C60 | 西班牙开局（鲁伊·洛佩斯） | `Ruy Lopez` |
| 8 | C70 | 西班牙开局（鲁伊·洛佩斯）：莫菲防御 | `Ruy Lopez: Morphy Defense` |
| 9 | C65 | 西班牙开局（鲁伊·洛佩斯）：柏林防御 | `Ruy Lopez: Berlin Defense` |
| 10 | C84 | 西班牙开局（鲁伊·洛佩斯）：封闭变例 | `Ruy Lopez: Closed` |
| 11 | C68 | 西班牙开局（鲁伊·洛佩斯）：兑换变例 | `Ruy Lopez: Exchange Variation` |
| 12 | C63 | 西班牙开局（鲁伊·洛佩斯）：施利曼防御 | `Ruy Lopez: Schliemann Defense` |
| 13 | C44 | 苏格兰开局 | `Scotch Game` |
| 14 | C45 | 苏格兰开局：古典变例 | `Scotch Game: Classical Variation` |
| 15 | C45 | 苏格兰开局：米塞斯变例 | `Scotch Game: Mieses Variation` |
| 16 | C42 | 俄罗斯防御（彼得罗夫防御） | `Petrov's Defense` |
| 17 | C42 | 俄罗斯防御（彼得罗夫防御）：斯塔福德弃兵 | `Petrov's Defense: Stafford Gambit` |
| 18 | C42 | 俄罗斯防御（彼得罗夫防御）：古典攻击 | `Petrov's Defense: Classical Attack` |
| 19 | C41 | 菲利多尔防御 | `Philidor Defense` |
| 20 | C25 | 维也纳开局 | `Vienna Game` |
| 21 | C29 | 维也纳开局：维也纳弃兵 | `Vienna Game: Vienna Gambit` |
| 22 | C30 | 王翼弃兵 | `King's Gambit` |
| 23 | C33 | 王翼弃兵接受 | `King's Gambit Accepted` |
| 24 | C39 | 王翼弃兵接受：基泽里茨基弃兵 | `King's Gambit Accepted: Kieseritzky Gambit` |
| 25 | C31 | 王翼弃兵拒绝：法尔克贝尔反弃兵 | `King's Gambit Declined: Falkbeer Countergambit` |
| 26 | C23 | 象开局 | `Bishop's Opening` |
| 27 | C47 | 四马开局 | `Four Knights Game` |
| 28 | C47 | 四马开局：万圣节弃兵 | `Four Knights Game: Halloween Gambit` |
| 29 | C20 | 王兵开局：早出后攻击 | `King's Pawn Game: Wayward Queen Attack` |
| 30 | B20 | 西西里防御 | `Sicilian Defense` |
| 31 | B90 | 西西里防御：纳伊多夫变例 | `Sicilian Defense: Najdorf Variation` |
| 32 | B70 | 西西里防御：龙式变例 | `Sicilian Defense: Dragon Variation` |
| 33 | B76 | 西西里防御：龙式变例，南斯拉夫攻击 | `Sicilian Defense: Dragon Variation, Yugoslav Attack` |
| 34 | B32 | 西西里防御：加速龙式 | `Sicilian Defense: Accelerated Dragon` |
| 35 | B56 | 西西里防御：古典变例 | `Sicilian Defense: Classical Variation` |
| 36 | B80 | 西西里防御：舍维宁根变例 | `Sicilian Defense: Scheveningen Variation` |
| 37 | B81 | 西西里防御：舍维宁根变例，凯列斯攻击 | `Sicilian Defense: Scheveningen Variation, Keres Attack` |
| 38 | B22 | 西西里防御：阿拉平变例 | `Sicilian Defense: Alapin Variation` |
| 39 | B21 | 西西里防御：史密斯-莫拉弃兵 | `Sicilian Defense: Smith-Morra Gambit` |
| 40 | B20 | 西西里防御：鲍德勒攻击 | `Sicilian Defense: Bowdler Attack` |
| 41 | B23 | 西西里防御：封闭变例 | `Sicilian Defense: Closed` |
| 42 | B51 | 西西里防御：莫斯科变例 | `Sicilian Defense: Moscow Variation` |
| 43 | B45 | 西西里防御：四马变例 | `Sicilian Defense: Four Knights Variation` |
| 44 | B30 | 西西里防御：老西西里 | `Sicilian Defense: Old Sicilian` |
| 45 | B33 | 西西里防御：拉斯克-佩利坎变例，斯维什尼科夫变例 | `Sicilian Defense: Lasker-Pelikan Variation, Sveshnikov Variation` |
| 46 | C00 | 法兰西防御 | `French Defense` |
| 47 | C02 | 法兰西防御：前进变例 | `French Defense: Advance Variation` |
| 48 | C01 | 法兰西防御：兑换变例 | `French Defense: Exchange Variation` |
| 49 | C03 | 法兰西防御：塔拉什变例 | `French Defense: Tarrasch Variation` |
| 50 | C15 | 法兰西防御：维纳维尔变例 | `French Defense: Winawer Variation` |
| 51 | C11 | 法兰西防御：古典变例 | `French Defense: Classical Variation` |
| 52 | B10 | 卡罗-康防御 | `Caro-Kann Defense` |
| 53 | B12 | 卡罗-康防御：前进变例 | `Caro-Kann Defense: Advance Variation` |
| 54 | B13 | 卡罗-康防御：兑换变例 | `Caro-Kann Defense: Exchange Variation` |
| 55 | B18 | 卡罗-康防御：古典变例 | `Caro-Kann Defense: Classical Variation` |
| 56 | B13 | 卡罗-康防御：帕诺夫攻击 | `Caro-Kann Defense: Panov Attack` |
| 57 | B01 | 斯堪的纳维亚防御 | `Scandinavian Defense` |
| 58 | B01 | 斯堪的纳维亚防御：米塞斯-科特奇变例 | `Scandinavian Defense: Mieses-Kotrč Variation` |
| 59 | B01 | 斯堪的纳维亚防御：主变例 | `Scandinavian Defense: Main Line` |
| 60 | B02 | 阿廖欣防御 | `Alekhine Defense` |
| 61 | B00 | 皮尔茨防御 | `Pirc Defense` |
| 62 | B06 | 现代防御 | `Modern Defense` |
| 63 | A48 | 伦敦体系 | `London System` |
| 64 | D06 | 后翼弃兵 | `Queen's Gambit` |
| 65 | D20 | 后翼弃兵接受 | `Queen's Gambit Accepted` |
| 66 | D30 | 后翼弃兵拒绝 | `Queen's Gambit Declined` |
| 67 | D60 | 后翼弃兵拒绝：正统防御 | `Queen's Gambit Declined: Orthodox Defense` |
| 68 | D10 | 斯拉夫防御 | `Slav Defense` |
| 69 | D43 | 半斯拉夫防御 | `Semi-Slav Defense` |
| 70 | E61 | 古印度防御 | `King's Indian Defense` |
| 71 | E20 | 尼姆佐维奇防御 | `Nimzo-Indian Defense` |
| 72 | A10 | 英国式开局 | `English Opening` |
| 73 | A30 | 英国式开局：对称变例 | `English Opening: Symmetrical Variation` |
| 74 | A80 | 荷兰防御 | `Dutch Defense` |
| 75 | A92 | 荷兰防御：石墙变例 | `Dutch Defense: Stonewall Variation` |
| 76 | D80 | 格林菲尔德防御 | `Grünfeld Defense` |
| 77 | A56 | 别诺尼防御 | `Benoni Defense` |
| 78 | E00 | 加泰罗尼亚开局 | `Catalan Opening` |
| 79 | A09 | 列蒂开局 | `Réti Opening` |
| 80 | A40 | 恩格伦德弃兵 | `Englund Gambit` |

## 已知取舍

- 中文名现在覆盖全部大类（149）和全部变例片段（2113）。冷门变例的人名/绰号按音译或意译，`check_terms.py`
  保证同一个名字全表一致；个别译法见 T-13 报告。
- 思路卡是教学文字，不是引擎评估；同一局面下不同水平的棋手可能有不同计划，卡片只给最主流的思路。
- Lichess 数据本身有几个拼写不统一的名字（`Grünfeld`、`Mieses-Kotrč` 等），脚本按原样保留，只在中文表里对齐。
- `cache/` 和 `.venv/` 已在 `.gitignore` 里排除，不提交；重新生成时自动下载。
