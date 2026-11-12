# 音效

全部来自 [Kenney](https://kenney.nl)（**CC0**），见 `art/SOURCES.md`。
重新生成：`python3 art/make_sfx.py`（源码和处理方式都在那个脚本里）。

格式统一：**Ogg Vorbis、单声道 44100 Hz**、峰值约 **-1 dBFS**、首尾静音已裁掉。
木质和暗色两套皮肤共用这一套。

| 文件 | 时长 | 大小 | 用途 |
|---|---|---|---|
| `move.ogg` | 0.13 s | 4.9 KB | 落子：木头「嗒」一声，短促 |
| `capture.ogg` | 0.31 s | 6.4 KB | 吃子：比落子重，带一点碰撞感 |
| `castle.ogg` | 0.24 s | 5.9 KB | 王车易位：两声很快的落子 |
| `check.ogg` | 0.22 s | 5.6 KB | 将军：落子 + 一个明显但不吓人的提示音 |
| `promote.ogg` | 0.87 s | 11.2 KB | 升变：落子 + 上行小动机 |
| `lift.ogg` | 0.05 s | 4.4 KB | 拿起棋子：很轻的一下 |
| `illegal.ogg` | 0.17 s | 5.6 KB | 走法不合法：轻柔的「不行」 |
| `game_start.ogg` | 0.56 s | 8.4 KB | 对局开始：短促上行 |
| `game_win.ogg` | 0.95 s | 12.4 KB | 赢棋：明亮上行 |
| `game_lose.ogg` | 1.37 s | 16.1 KB | 输棋：下行 |
| `game_draw.ogg` | 1.14 s | 12.8 KB | 和棋：平稳收束 |
| `notify.ogg` | 0.29 s | 5.3 KB | 教练提示：轻 |

合计 132 KB。

用法建议：`move` / `capture` 每次落子放一次；`castle` 用易位专用的两声；
`check` 在将军时叠在落子之后；`lift` 在拿起棋子那一刻放，音量可以再压低
（它在设置里和触感一起能关）。

不要把这些文件改回 WAV/MP3 —— Android 上 Ogg Vorbis 解码开销低，体积也小。
