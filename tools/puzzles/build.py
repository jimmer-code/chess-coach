#!/usr/bin/env python3
"""从 Lichess 谜题库（CC0）分层抽样，生成 App 用的只读 SQLite 题库。

用法：
  ~/.venvs/main/bin/python tools/puzzles/build.py \
      --input tools/puzzles/cache/lichess_db_puzzle.csv.zst \
      --out app/src/main/assets/puzzles/puzzles.db

可重复运行：同一个输入 + 同一个种子生成的题目 id 集合完全一样。
中间数据写系统临时目录，跑完删掉，不会在仓库里留下解压后的 CSV。
"""

from __future__ import annotations

import argparse
import io
import os
import random
import shutil
import sqlite3
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path

SCHEMA_VERSION = "1"
DEFAULT_SEED = 20261113

PHASE_OPENING, PHASE_MIDDLEGAME, PHASE_ENDGAME = 0, 1, 2
PHASE_NAMES = {PHASE_OPENING: "开局", PHASE_MIDDLEGAME: "中局", PHASE_ENDGAME: "残局"}
PHASE_THEMES = {
    PHASE_OPENING: "opening",
    PHASE_MIDDLEGAME: "middlegame",
    PHASE_ENDGAME: "endgame",
}
QUOTAS = {PHASE_OPENING: 15000, PHASE_MIDDLEGAME: 50000, PHASE_ENDGAME: 35000}

RATING_MIN, RATING_MAX = 400, 2400
BUCKET_WIDTH = 100
BUCKET_COUNT = 20  # 400-499 … 2300-2399；2400 归到最后一档
BUCKETS = [
    (RATING_MIN + i * BUCKET_WIDTH, RATING_MIN + (i + 1) * BUCKET_WIDTH - 1)
    for i in range(BUCKET_COUNT)
]

MIN_POPULARITY = 80
MIN_PLAYS = 300
MIN_PLAYS_RELAXED = 100
MAX_RATING_DEVIATION = 90

MIDDLEGAME_THEMES = [
    "fork", "pin", "skewer", "discoveredAttack", "discoveredCheck", "doubleCheck",
    "sacrifice", "deflection", "attraction", "capturingDefender", "clearance",
    "interference", "hangingPiece", "trappedPiece", "backRankMate", "mateIn1",
    "mateIn2", "mateIn3", "smotheredMate", "quietMove", "intermezzo", "defensiveMove",
    "xRayAttack", "zugzwang",
]
ENDGAME_THEMES = [
    "pawnEndgame", "rookEndgame", "queenEndgame", "queenRookEndgame", "bishopEndgame",
    "knightEndgame", "promotion", "advancedPawn", "underPromotion", "zugzwang", "mate",
]
PHASE_COVER_THEMES = {PHASE_MIDDLEGAME: MIDDLEGAME_THEMES, PHASE_ENDGAME: ENDGAME_THEMES}
THEME_COVER_MIN = 30
FAMILY_COVER_MIN = 100
FAMILY_COVER_TOP = 30

MATE_THEMES = {"mate", "mateIn1", "mateIn2", "mateIn3", "mateIn4", "mateIn5"}


# --------------------------------------------------------------------------- #
# 读源数据
# --------------------------------------------------------------------------- #

def open_source(path: Path):
    """按扩展名流式打开 .zst 或 .csv，返回文本行迭代器。"""
    raw = open(path, "rb")
    if path.suffix == ".zst":
        import zstandard

        reader = zstandard.ZstdDecompressor().stream_reader(raw)
        text = io.TextIOWrapper(reader, encoding="utf-8", newline="")
    else:
        text = io.TextIOWrapper(raw, encoding="utf-8", newline="")
    return raw, text


def bucket_of(rating: int) -> int:
    idx = (rating - RATING_MIN) // BUCKET_WIDTH
    return max(0, min(idx, BUCKET_COUNT - 1))


def phase_of(themes: list[str]) -> int | None:
    found = [p for p, key in PHASE_THEMES.items() if key in themes]
    if len(found) != 1:
        return None
    return found[0]


def scan(input_path: Path, workdir: Path, stats: dict) -> sqlite3.Connection:
    """扫描整个题库，把通过基础质量筛的题写进临时库。"""
    db_path = workdir / "candidates.db"
    if db_path.exists():
        db_path.unlink()
    con = sqlite3.connect(db_path)
    con.execute("PRAGMA journal_mode=OFF")
    con.execute("PRAGMA synchronous=OFF")
    con.execute(
        """
        CREATE TABLE cand(
          id TEXT PRIMARY KEY,
          fen TEXT NOT NULL,
          moves TEXT NOT NULL,
          rating INTEGER NOT NULL,
          rd INTEGER NOT NULL,
          popularity INTEGER NOT NULL,
          plays INTEGER NOT NULL,
          themes TEXT NOT NULL,
          opening TEXT,
          family TEXT,
          phase INTEGER NOT NULL,
          bucket INTEGER NOT NULL,
          strict INTEGER NOT NULL
        ) WITHOUT ROWID
        """
    )
    raw, text = open_source(input_path)
    batch: list[tuple] = []
    rows = 0
    try:
        header = next(text).rstrip("\n").split(",")
        expected = [
            "PuzzleId", "FEN", "Moves", "Rating", "RatingDeviation", "Popularity",
            "NbPlays", "Themes", "GameUrl", "OpeningTags", "DailyDate",
        ]
        if header[:11] != expected:
            raise SystemExit(f"CSV 表头不符：{header}")

        for line in text:
            rows += 1
            parts = line.rstrip("\n").split(",")
            if len(parts) < 11:
                stats["bad_rows"] += 1
                continue
            pid = parts[0]
            fen = parts[1]
            moves = parts[2]
            try:
                rating = int(parts[3])
                rd = int(parts[4])
                popularity = int(parts[5])
                plays = int(parts[6])
            except ValueError:
                stats["bad_rows"] += 1
                continue
            themes = parts[7].split() if parts[7] else []
            opening = parts[9].strip()
            family = opening.split()[0] if opening else None

            if rating < RATING_MIN or rating > RATING_MAX:
                stats["drop_rating"] += 1
                continue
            if popularity < MIN_POPULARITY:
                stats["drop_popularity"] += 1
                continue
            if rd > MAX_RATING_DEVIATION:
                stats["drop_rd"] += 1
                continue
            if plays < MIN_PLAYS_RELAXED:
                stats["drop_plays"] += 1
                continue
            phase = phase_of(themes)
            if phase is None:
                stats["drop_phase"] += 1
                continue

            batch.append(
                (
                    pid, fen, moves, rating, rd, popularity, plays, " ".join(themes),
                    opening or None, family, phase, bucket_of(rating),
                    1 if plays >= MIN_PLAYS else 0,
                )
            )
            if len(batch) >= 20000:
                con.executemany("INSERT OR IGNORE INTO cand VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", batch)
                batch.clear()
        if batch:
            con.executemany("INSERT OR IGNORE INTO cand VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", batch)
    finally:
        text.close()
        raw.close()

    stats["rows"] = rows
    con.execute("CREATE INDEX cand_phase_bucket ON cand(phase, bucket)")
    con.commit()
    stats["candidates"] = con.execute("SELECT COUNT(*) FROM cand").fetchone()[0]
    return con


# --------------------------------------------------------------------------- #
# 名额分配
# --------------------------------------------------------------------------- #

def redistribute(targets: list[int], capacity: list[int]) -> list[int]:
    """某个档不够时，把多出的名额由近到远分给相邻的还有余量的档。"""
    targets = list(targets)
    n = len(targets)
    for _ in range(200):
        excess = []
        for b in range(n):
            if targets[b] > capacity[b]:
                excess.append((b, targets[b] - capacity[b]))
                targets[b] = capacity[b]
        if not excess:
            return targets
        progressed = False
        for src, need in excess:
            for dist in range(1, n):
                if need <= 0:
                    break
                ring = [x for x in (src - dist, src + dist) if 0 <= x < n]
                for x in ring:
                    if need <= 0:
                        break
                    spare = capacity[x] - targets[x]
                    if spare <= 0:
                        continue
                    share = -(-need // len(ring))  # ceil
                    take = min(spare, need, share)
                    targets[x] += take
                    need -= take
                    progressed = True
        if not progressed:
            return targets
    return targets


# --------------------------------------------------------------------------- #
# 校验
# --------------------------------------------------------------------------- #

def validate(row: dict) -> str | None:
    """返回 None 表示通过，否则返回丢弃原因。"""
    import chess

    try:
        board = chess.Board(row["fen"])
    except ValueError:
        return "fen_illegal"
    if not board.is_valid():
        return "fen_illegal"

    moves = row["moves"].split()
    if not moves:
        return "moves_empty"
    for uci in moves:
        try:
            move = chess.Move.from_uci(uci)
        except ValueError:
            return "move_illegal"
        if move not in board.legal_moves:
            return "move_illegal"
        board.push(move)

    themes = set(row["themes"].split())
    if themes & MATE_THEMES:
        if not board.is_checkmate():
            return "mate_not_mate"
    return None


# --------------------------------------------------------------------------- #
# 抽样
# --------------------------------------------------------------------------- #

def rows_of_bucket(con: sqlite3.Connection, phase: int, bucket: int) -> list[dict]:
    cur = con.execute(
        """
        SELECT id, fen, moves, rating, popularity, plays, themes, opening, family, strict, bucket, phase
        FROM cand WHERE phase=? AND bucket=? ORDER BY id
        """,
        (phase, bucket),
    )
    cols = [c[0] for c in cur.description]
    return [dict(zip(cols, r)) for r in cur]


class Selector:
    def __init__(self, rng: random.Random, stats: dict):
        self.rng = rng
        self.stats = stats
        self.selected: list[dict] = []

    def take(self, rows: list[dict], need: int) -> list[dict]:
        """按给定顺序校验并取前 need 道，返回取中的行。"""
        got = []
        for row in rows:
            if len(got) >= need:
                break
            if row["id"] in self._seen:
                continue
            reason = validate(row)
            if reason:
                self.stats["drop_" + reason] += 1
                continue
            self._seen.add(row["id"])
            got.append(row)
        return got

    def begin(self):
        self._seen: set[str] = set()


def select_phase(con, phase: int, targets: list[int], rng, stats) -> list[dict]:
    sel = Selector(rng, stats)
    sel.begin()
    chosen: list[dict] = []

    # 开局：先算题量最多的 30 个大类
    top_families: list[str] = []
    if phase == PHASE_OPENING:
        top_families = [
            r[0] for r in con.execute(
                """
                SELECT family, COUNT(*) c FROM cand
                WHERE phase=? AND family IS NOT NULL
                GROUP BY family ORDER BY c DESC, family LIMIT ?
                """,
                (phase, FAMILY_COVER_TOP),
            )
        ]

    family_target: dict[str, int] = {}
    if top_families:
        placeholders = ",".join("?" * len(top_families))
        for fam, cnt in con.execute(
            f"SELECT family, COUNT(*) FROM cand WHERE phase=? AND family IN ({placeholders}) GROUP BY family",
            [phase, *top_families],
        ):
            family_target[fam] = min(cnt, FAMILY_COVER_MIN)

    # 每个档先取出全部候选；开局大类名额按可用档位均摊
    fam_reserved: dict[int, dict[str, int]] = {b: {} for b in range(BUCKET_COUNT)}
    if top_families:
        for fam in top_families:
            per_bucket = {
                b: c for b, c in con.execute(
                    "SELECT bucket, COUNT(*) FROM cand WHERE phase=? AND family=? GROUP BY bucket",
                    (phase, fam),
                )
            }
            left = family_target.get(fam, 0)
            if left <= 0:
                continue
            buckets = sorted(per_bucket)
            while left > 0 and buckets:
                share = -(-left // len(buckets))  # ceil
                progressed = False
                for b in buckets:
                    if left <= 0:
                        break
                    room = per_bucket[b] - fam_reserved[b].get(fam, 0)
                    take = min(room, share, left)
                    if take > 0:
                        fam_reserved[b][fam] = fam_reserved[b].get(fam, 0) + take
                        left -= take
                        progressed = True
                if not progressed:
                    break

    for bucket in range(BUCKET_COUNT):
        need = targets[bucket]
        if need <= 0:
            continue
        rows = rows_of_bucket(con, phase, bucket)
        strict_rows = [r for r in rows if r["strict"]]
        relaxed_rows = [r for r in rows if not r["strict"]]
        pool = strict_rows + relaxed_rows

        ordered: list[dict] = []
        used_ids: set[str] = set()

        # 1) 开局大类保底（只在当前档内取；严格筛过的优先）
        if fam_reserved[bucket]:
            cover = strict_rows + relaxed_rows
            for fam, want in fam_reserved[bucket].items():
                cands = [r for r in cover if r["family"] == fam and r["id"] not in used_ids]
                picked = sel.take(cands, min(want, need))
                for r in picked:
                    used_ids.add(r["id"])
                ordered.extend(picked)

        # 2) 主题保底（中局、残局）
        themes = PHASE_COVER_THEMES.get(phase, [])
        cover = strict_rows + relaxed_rows
        for theme in themes:
            if len(ordered) >= need:
                break
            cands = [r for r in cover if theme in r["themes"].split() and r["id"] not in used_ids]
            picked = sel.take(cands, min(THEME_COVER_MIN, need - len(ordered)))
            for r in picked:
                used_ids.add(r["id"])
            ordered.extend(picked)

        # 3) 剩余名额随机抽（先严格筛过的，再放宽 NbPlays 的）
        if len(ordered) < need:
            rest = [r for r in strict_rows if r["id"] not in used_ids]
            rng.shuffle(rest)
            picked = sel.take(rest, need - len(ordered))
            for r in picked:
                used_ids.add(r["id"])
            ordered.extend(picked)

        # 严格筛过的凑不够本档名额时，用放宽 NbPlays 的题补足
        if len(ordered) < need:
            rest = [r for r in relaxed_rows if r["id"] not in used_ids]
            rng.shuffle(rest)
            picked = sel.take(rest, need - len(ordered))
            for r in picked:
                used_ids.add(r["id"])
            ordered.extend(picked)

        relaxed_used = sum(1 for r in ordered if not r["strict"])
        if relaxed_used:
            stats["relaxed_buckets"].append(
                (PHASE_NAMES[phase], bucket_label(bucket), relaxed_used)
            )
        if len(ordered) < need:
            stats["short_buckets"].append(
                (PHASE_NAMES[phase], bucket_label(bucket), need - len(ordered))
            )
        chosen.extend(ordered)

    # 开局大类保底没达标的，在同档内换成该大类的题（不换掉已保底的题）
    if top_families:
        chosen = repair_families(chosen, con, phase, family_target, targets, rng, stats)

    return chosen


def repair_families(chosen, con, phase, family_target, targets, rng, stats):
    counts: dict[str, int] = {}
    for r in chosen:
        if r["family"]:
            counts[r["family"]] = counts.get(r["family"], 0) + 1
    by_bucket: dict[int, list[dict]] = {}
    for r in chosen:
        by_bucket.setdefault(r["bucket"], []).append(r)

    for fam in sorted(family_target, key=lambda f: counts.get(f, 0) - family_target[f]):
        deficit = family_target[fam] - counts.get(fam, 0)
        if deficit <= 0:
            continue
        for bucket in range(BUCKET_COUNT):
            if deficit <= 0:
                break
            in_bucket = by_bucket.get(bucket, [])
            if len(in_bucket) < targets[bucket]:
                continue
            surplus = [
                r for r in in_bucket
                if r["family"] != fam and counts.get(r["family"], 0) > family_target.get(r["family"], FAMILY_COVER_MIN)
            ]
            if not surplus:
                continue
            cands = [
                r for r in rows_of_bucket(con, phase, bucket)
                if r["family"] == fam and r["id"] not in {x["id"] for x in chosen}
            ]
            rng.shuffle(cands)
            for cand in cands:
                if deficit <= 0 or not surplus:
                    break
                if validate(cand):
                    continue
                victim = surplus.pop(rng.randrange(len(surplus)))
                in_bucket.remove(victim)
                chosen.remove(victim)
                counts[victim["family"]] -= 1
                in_bucket.append(cand)
                chosen.append(cand)
                counts[fam] = counts.get(fam, 0) + 1
                deficit -= 1
    return chosen


def bucket_label(b: int) -> str:
    lo, hi = BUCKETS[b]
    return f"{lo}-{hi}"


# --------------------------------------------------------------------------- #
# 写库
# --------------------------------------------------------------------------- #

def build_targets(con, phase: int) -> list[int]:
    capacity = [
        con.execute(
            "SELECT COUNT(*) FROM cand WHERE phase=? AND bucket=?", (phase, bucket)
        ).fetchone()[0]
        for bucket in range(BUCKET_COUNT)
    ]
    return redistribute([QUOTAS[phase] // BUCKET_COUNT] * BUCKET_COUNT, capacity)


def write_db(out_path: Path, rows: list[dict], meta: dict[str, str]):
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp = out_path.with_suffix(out_path.suffix + ".tmp")
    if tmp.exists():
        tmp.unlink()
    con = sqlite3.connect(tmp)
    con.executescript(
        """
        CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);
        CREATE TABLE puzzles(
          id TEXT PRIMARY KEY,
          fen TEXT NOT NULL,
          moves TEXT NOT NULL,
          rating INTEGER NOT NULL,
          phase INTEGER NOT NULL,
          themes TEXT NOT NULL,
          opening TEXT,
          family TEXT,
          popularity INTEGER NOT NULL,
          plays INTEGER NOT NULL
        ) WITHOUT ROWID;
        CREATE TABLE puzzle_themes(
          theme TEXT NOT NULL,
          rating INTEGER NOT NULL,
          id TEXT NOT NULL,
          PRIMARY KEY(theme, rating, id)
        ) WITHOUT ROWID;
        """
    )
    con.executemany(
        "INSERT INTO meta VALUES (?,?)",
        [(k, str(v)) for k, v in meta.items()],
    )
    con.executemany(
        "INSERT INTO puzzles VALUES (?,?,?,?,?,?,?,?,?,?)",
        [
            (
                r["id"], r["fen"], r["moves"], r["rating"], r["phase"], r["themes"],
                r["opening"], r["family"], r["popularity"], r["plays"],
            )
            for r in rows
        ],
    )
    theme_rows = []
    for r in rows:
        for theme in r["themes"].split():
            theme_rows.append((theme, r["rating"], r["id"]))
    con.executemany("INSERT INTO puzzle_themes VALUES (?,?,?)", theme_rows)
    con.executescript(
        """
        CREATE INDEX puzzles_phase_rating ON puzzles(phase, rating);
        CREATE INDEX puzzles_family_rating ON puzzles(family, rating);
        """
    )
    con.commit()
    con.execute("VACUUM")
    con.commit()
    con.close()
    os.replace(tmp, out_path)


# --------------------------------------------------------------------------- #
# 统计
# --------------------------------------------------------------------------- #

def write_stats(path: Path, rows: list[dict], stats: dict, out_path: Path, meta: dict[str, str]):
    by_phase_bucket: dict[tuple[int, int], int] = {}
    by_theme: dict[str, int] = {}
    by_family: dict[str, int] = {}
    for r in rows:
        b = bucket_of(r["rating"])
        by_phase_bucket[(r["phase"], b)] = by_phase_bucket.get((r["phase"], b), 0) + 1
        for t in r["themes"].split():
            by_theme[t] = by_theme.get(t, 0) + 1
        if r["phase"] == PHASE_OPENING and r["family"]:
            by_family[r["family"]] = by_family.get(r["family"], 0) + 1

    size = out_path.stat().st_size if out_path.exists() else 0
    lines = []
    lines.append("# 题库统计\n")
    lines.append("由 `tools/puzzles/build.py` 自动生成，不要手改。\n")
    lines.append(f"- 生成时间：{meta['built_at']}")
    lines.append(f"- 数据源：{meta['source']}")
    lines.append(f"- schema：{meta['schema']}")
    lines.append(f"- 随机种子：{meta['seed']}")
    lines.append(f"- 题数：{meta['count']}")
    lines.append(f"- 文件大小：{size} 字节（{size / 1024 / 1024:.2f} MB）")
    lines.append(f"- 源文件行数：{stats.get('rows', 0)}，通过基础质量筛：{stats.get('candidates', 0)}\n")

    lines.append("## 各阶段 × 难度档\n")
    lines.append("| 难度档 | 开局 | 中局 | 残局 | 合计 |")
    lines.append("|---|---|---|---|---|")
    for b in range(BUCKET_COUNT):
        cols = [by_phase_bucket.get((p, b), 0) for p in (PHASE_OPENING, PHASE_MIDDLEGAME, PHASE_ENDGAME)]
        lines.append(f"| {bucket_label(b)} | {cols[0]} | {cols[1]} | {cols[2]} | {sum(cols)} |")
    totals = [
        sum(1 for r in rows if r["phase"] == p)
        for p in (PHASE_OPENING, PHASE_MIDDLEGAME, PHASE_ENDGAME)
    ]
    lines.append(f"| 合计 | {totals[0]} | {totals[1]} | {totals[2]} | {sum(totals)} |\n")
    lines.append("名额：开局 15000、中局 50000、残局 35000。\n")

    lines.append("## 各主题题数\n")
    lines.append("| 主题 | 题数 |")
    lines.append("|---|---|")
    for theme, cnt in sorted(by_theme.items(), key=lambda kv: (-kv[1], kv[0])):
        lines.append(f"| {theme} | {cnt} |")
    lines.append("")

    lines.append("## 开局阶段题量前 30 大类\n")
    lines.append("只统计开局阶段的题；`family` 取 OpeningTags 第一个。\n")
    lines.append("| 开局大类 | 题数 |")
    lines.append("|---|---|")
    for fam, cnt in sorted(by_family.items(), key=lambda kv: (-kv[1], kv[0]))[:FAMILY_COVER_TOP]:
        lines.append(f"| {fam} | {cnt} |")
    lines.append("")

    lines.append("## 丢弃\n")
    lines.append("| 原因 | 数量 |")
    lines.append("|---|---|")
    reason_names = {
        "drop_rating": "难度分不在 400～2400",
        "drop_popularity": f"Popularity < {MIN_POPULARITY}",
        "drop_rd": f"RatingDeviation > {MAX_RATING_DEVIATION}",
        "drop_plays": f"NbPlays < {MIN_PLAYS_RELAXED}",
        "drop_phase": "阶段主题不是恰好一个",
        "bad_rows": "列数或数字格式不对",
        "drop_fen_illegal": "FEN 不合法",
        "drop_moves_empty": "Moves 为空",
        "drop_move_illegal": "着法不合法",
        "drop_mate_not_mate": "杀题最后一步不是将死",
    }
    for key, name in reason_names.items():
        lines.append(f"| {name} | {stats.get(key, 0)} |")
    lines.append("")

    lines.append("## 名额调整\n")
    if stats["relaxed_buckets"]:
        lines.append("下列档严格筛（NbPlays ≥ 300）不够，按任务允许把 NbPlays 放宽到 ≥ 100 补足：\n")
        lines.append("| 阶段 | 难度档 | 放宽后补入 |")
        lines.append("|---|---|---|")
        for phase, bucket, n in stats["relaxed_buckets"]:
            lines.append(f"| {phase} | {bucket} | {n} |")
    else:
        lines.append("没有档需要放宽 NbPlays。")
    lines.append("")
    if stats["short_buckets"]:
        lines.append("下列档即使放宽也凑不够：\n")
        lines.append("| 阶段 | 难度档 | 缺 |")
        lines.append("|---|---|---|")
        for phase, bucket, n in stats["short_buckets"]:
            lines.append(f"| {phase} | {bucket} | {n} |")
        lines.append("")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


# --------------------------------------------------------------------------- #
# 入口
# --------------------------------------------------------------------------- #

def main() -> int:
    here = Path(__file__).resolve().parent
    repo = here.parent.parent
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--input", required=True, help="lichess_db_puzzle.csv.zst（或 .csv）")
    ap.add_argument("--out", default=str(repo / "app/src/main/assets/puzzles/puzzles.db"))
    ap.add_argument("--stats", default=str(here / "STATS.md"))
    ap.add_argument("--seed", type=int, default=DEFAULT_SEED)
    args = ap.parse_args()

    input_path = Path(args.input)
    if not input_path.exists():
        print(f"输入文件不存在：{input_path}", file=sys.stderr)
        return 2
    out_path = Path(args.out)

    started = time.time()
    stats = {
        "relaxed_buckets": [],
        "short_buckets": [],
    }
    for key in (
        "drop_rating", "drop_popularity", "drop_rd", "drop_plays", "drop_phase", "bad_rows",
        "drop_fen_illegal", "drop_moves_empty", "drop_move_illegal", "drop_mate_not_mate",
    ):
        stats.setdefault(key, 0)

    workdir = Path(tempfile.mkdtemp(prefix="chessy-puzzles-"))
    try:
        print("扫描题库……", flush=True)
        con = scan(input_path, workdir, stats)
        print(
            f"  读入 {stats['rows']} 行，基础质量筛后 {stats['candidates']} 道"
            f"（{time.time() - started:.1f}s）",
            flush=True,
        )

        rng = random.Random(args.seed)
        all_rows: list[dict] = []
        for phase in (PHASE_OPENING, PHASE_MIDDLEGAME, PHASE_ENDGAME):
            targets = build_targets(con, phase)
            print(f"{PHASE_NAMES[phase]}：名额 {sum(targets)}", flush=True)
            rows = select_phase(con, phase, targets, rng, stats)
            print(f"  选中 {len(rows)} 道（{time.time() - started:.1f}s）", flush=True)
            all_rows.extend(rows)

        # 库里按 id 排序，输出稳定
        all_rows.sort(key=lambda r: r["id"])
        built_at = datetime.now(timezone.utc).replace(microsecond=0).isoformat()
        source = f"{input_path.name} {source_date(input_path)}"
        meta = {
            "schema": SCHEMA_VERSION,
            "source": source,
            "count": len(all_rows),
            "built_at": built_at,
            "seed": args.seed,
        }
        print(f"写库：{out_path}", flush=True)
        write_db(out_path, all_rows, meta)
        write_stats(Path(args.stats), all_rows, stats, out_path, meta)
        print(f"完成：{len(all_rows)} 道，{out_path.stat().st_size / 1024 / 1024:.2f} MB，"
              f"总耗时 {time.time() - started:.1f}s", flush=True)
        con.close()
    finally:
        shutil.rmtree(workdir, ignore_errors=True)
    return 0


def source_date(path: Path) -> str:
    """源文件日期：优先用下载时服务器给的 Last-Modified 记录，没有就用文件修改日期。"""
    stamp = path.with_suffix(path.suffix + ".modified")
    if stamp.exists():
        return stamp.read_text(encoding="utf-8").strip()
    return datetime.fromtimestamp(path.stat().st_mtime).strftime("%Y-%m-%d")


if __name__ == "__main__":
    raise SystemExit(main())
