# 练习题库（PLAN ⑧）

`build.py` 从 Lichess 谜题库（CC0，https://database.lichess.org/#puzzles）抽约 10 万道题，生成
`app/src/main/assets/puzzles/puzzles.db`（只读 SQLite，进 Git）。下载缓存放 `tools/puzzles/cache/`（不进 Git）。

## 表结构（约定，Claude 维护；改表结构要同时改 `meta.schema` 和 App 里的读取代码）

```sql
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);
-- schema = '1'；source = 'lichess_db_puzzle.csv.zst <下载日期>'；count = 题数；built_at = ISO 时间；seed = 抽样种子

CREATE TABLE puzzles(
  id TEXT PRIMARY KEY,          -- Lichess PuzzleId
  fen TEXT NOT NULL,            -- 对方第一步之前的局面（Lichess 原样）
  moves TEXT NOT NULL,          -- UCI，空格分隔；第一步是对方的
  rating INTEGER NOT NULL,
  phase INTEGER NOT NULL,       -- 0 开局 / 1 中局 / 2 残局（来自 opening / middlegame / endgame 主题）
  themes TEXT NOT NULL,         -- Lichess 主题键，空格分隔，原样顺序
  opening TEXT,                 -- OpeningTags 原样（空格分隔）；没有时 NULL
  family TEXT,                  -- OpeningTags 第一个（开局大类，如 Italian_Game）；没有时 NULL
  popularity INTEGER NOT NULL,
  plays INTEGER NOT NULL
) WITHOUT ROWID;
CREATE INDEX puzzles_phase_rating ON puzzles(phase, rating);
CREATE INDEX puzzles_family_rating ON puzzles(family, rating);

-- 按主题选题用：每道题的每个主题一行
CREATE TABLE puzzle_themes(
  theme TEXT NOT NULL,
  rating INTEGER NOT NULL,
  id TEXT NOT NULL,
  PRIMARY KEY(theme, rating, id)
) WITHOUT ROWID;
```

主题中文名在 `puzzles/src/main/resources/puzzles/themes.tsv`。
