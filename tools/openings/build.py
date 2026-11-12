#!/usr/bin/env python3
"""生成 :openings 模块的两个 JSON 资源。

数据来源：Lichess chess-openings（CC0），锁定在下面的 COMMIT。
输入：
  cache/{a..e}.tsv        Lichess 原始数据（缺失时自动下载）
  zh_names.tsv            英文片段 -> 中文译名（按片段拼接）
  ideas_src.json          思路卡原文（中文）
输出：
  openings/src/main/resources/openings/openings.json
  openings/src/main/resources/openings/ideas.json

用法：
  python3 tools/openings/build.py
  python3 tools/openings/build.py --check   # 不写文件，只校验并打印统计

脚本可重复运行，输出确定（所有集合按固定顺序排序）。
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import unicodedata
import urllib.request
from pathlib import Path

import chess

# Lichess chess-openings 的 commit（锁定）。升级时改这里，然后重跑并提交新的资源。
REPO = "lichess-org/chess-openings"
COMMIT = "3ba6b20d31b2e6125cb0e6a2e792f400717d9d39"
FILES = ("a.tsv", "b.tsv", "c.tsv", "d.tsv", "e.tsv")
RAW_URL = "https://raw.githubusercontent.com/{repo}/{commit}/{name}"

HERE = Path(__file__).resolve().parent
CACHE = HERE / "cache"
ZH_TSV = HERE / "zh_names.tsv"
IDEAS_SRC = HERE / "ideas_src.json"
REPO_ROOT = HERE.parent.parent
OUT_DIR = REPO_ROOT / "openings" / "src" / "main" / "resources" / "openings"
OUT_OPENINGS = OUT_DIR / "openings.json"
OUT_IDEAS = OUT_DIR / "ideas.json"

MOVE_NO = re.compile(r"\d+\.(\.\.)?")


# ---------------------------------------------------------------- 数据下载 / 解析


def fetch(name: str) -> Path:
    dest = CACHE / name
    if dest.exists() and dest.stat().st_size > 0:
        return dest
    CACHE.mkdir(parents=True, exist_ok=True)
    url = RAW_URL.format(repo=REPO, commit=COMMIT, name=name)
    print(f"下载 {url}")
    with urllib.request.urlopen(url, timeout=60) as resp:
        data = resp.read()
    dest.write_bytes(data)
    return dest


def read_rows():
    rows = []
    for name in FILES:
        path = fetch(name)
        lines = path.read_text(encoding="utf-8").splitlines()
        header = lines[0].split("\t")
        assert header == ["eco", "name", "pgn"], (path, header)
        for line in lines[1:]:
            if not line.strip():
                continue
            eco, op_name, pgn = line.split("\t")
            rows.append((eco, op_name, pgn))
    return rows


def san_tokens(pgn: str):
    text = MOVE_NO.sub(" ", pgn)
    return [t for t in text.split() if t]


def play_line(pgn: str):
    """走完一条 PGN，返回 (UCI 着法列表, 路径上每一步的局面键列表)。

    路径列表的第 0 项是初始局面，之后每走一步追加一个局面键。
    局面键 = FEN 前四段（python-chess 的 board.epd()）。
    """
    board = chess.Board()
    uci = []
    path = [board.epd()]
    for token in san_tokens(pgn):
        token = token.replace("!", "").replace("?", "").replace("+", "").replace("#", "")
        move = board.parse_san(token)
        uci.append(move.uci())
        board.push(move)
        path.append(board.epd())
    return uci, path


# ---------------------------------------------------------------- 名称处理


def split_name(name: str):
    """'Family: Variation, Sub' -> (family, [variation, sub])。"""
    if ":" in name:
        family, rest = name.split(":", 1)
        return family.strip(), [s.strip() for s in rest.split(",") if s.strip()]
    return name.strip(), []


def slug(text: str) -> str:
    """稳定的 family id：去变音符号，转小写，非字母数字变连字符。"""
    normalized = unicodedata.normalize("NFKD", text)
    ascii_text = normalized.encode("ascii", "ignore").decode("ascii").lower()
    return re.sub(r"[^a-z0-9]+", "-", ascii_text).strip("-")


def load_translations():
    table = {}
    notes = {}
    with ZH_TSV.open(encoding="utf-8") as fh:
        header = fh.readline().rstrip("\n").split("\t")
        assert header[:2] == ["english", "chinese"], header
        for line in fh:
            line = line.rstrip("\n")
            if not line.strip() or line.startswith("#"):
                continue
            parts = line.split("\t")
            english = parts[0].strip()
            chinese = parts[1].strip() if len(parts) > 1 else ""
            note = parts[2].strip() if len(parts) > 2 else ""
            if english in table and table[english] != chinese:
                sys.exit(f"zh_names.tsv 重复条目且译名冲突：{english}")
            table[english] = chinese
            notes[english] = note
    return table, notes


def translate(table, text):
    """整段精确匹配；没有译名返回 None。"""
    return table.get(text) or None


def build_zh_name(table, family: str, variations):
    family_zh = translate(table, family)
    var_zh = [translate(table, v) for v in variations]
    if variations and all(v is not None for v in var_zh):
        variation_zh = "，".join(var_zh)
        prefix = family_zh or family
        return f"{prefix}：{variation_zh}", family_zh, variation_zh
    if variations:
        # 有变例没译名：大类照译，变例保留英文原文（不硬译）。
        joined = "，".join(var_zh[i] or variations[i] for i in range(len(variations)))
        prefix = family_zh or family
        return f"{prefix}：{joined}", family_zh, joined
    return family_zh or family, family_zh, None


# ---------------------------------------------------------------- 主流程


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="只校验并打印统计，不写文件")
    args = ap.parse_args()

    table, notes = load_translations()
    rows = read_rows()
    print(f"Lichess {REPO} @ {COMMIT}")
    print(f"原始行数 {len(rows)}")

    # 每一行 PGN 的终局面都要收录（同一名字的不同线路往往走到不同局面）。
    # 另外给每个名字记下最短线路（平手按 PGN 字典序），用于取 ECO、定位思路卡。
    best = {}
    rows_by_position = {}
    for eco, name, pgn in rows:
        uci, path = play_line(pgn)
        key = path[-1]
        candidate = (len(uci), pgn, eco, uci, key)
        if name not in best or candidate[:2] < best[name][:2]:
            best[name] = candidate
        rows_by_position.setdefault(key, []).append((name, eco, uci))

    # 一个局面只保留一个名字：优先有思路卡的，其次线路最短，再按名字字典序。
    ideas_src = json.loads(IDEAS_SRC.read_text(encoding="utf-8"))
    cards = ideas_src["cards"]
    card_names = {c["name"] for c in cards}

    by_position = {}
    for key, entries in rows_by_position.items():
        for name, eco, uci in entries:
            rank = (name not in card_names, len(uci), name)
            prev = by_position.get(key)
            if prev is None or rank < prev[0]:
                by_position[key] = (rank, name, eco, uci)

    collisions = {
        key: sorted({entry[0] for entry in entries})
        for key, entries in rows_by_position.items()
        if len({entry[0] for entry in entries}) > 1
    }

    families = {}
    for name in best:
        family, _ = split_name(name)
        families.setdefault(slug(family), family)

    family_id = {en: fid for fid, en in families.items()}

    # 名字表每个名字只存一次（ECO 取该名字最短线路那一行的），位置里的下标指向它。
    names = []
    name_index = {}
    for name in sorted(best):
        eco = best[name][2]
        family, variations = split_name(name)
        fid = family_id[family]
        name_zh, family_zh, variation_zh = build_zh_name(table, family, variations)
        name_index[name] = len(names)
        names.append(
            {
                "eco": eco,
                "en": name,
                "zh": name_zh,
                "fam": fid,
                "var": variation_zh,
            }
        )

    positions = []
    for key in sorted(by_position):
        _, name, _, uci = by_position[key]
        positions.append([key, name_index[name], " ".join(uci)])

    # 校验：每个 PGN 都能走完（play_line 内部已抛异常），局面键唯一。
    assert len(positions) == len({p[0] for p in positions}), "局面键不唯一"
    for key, _, _ in positions:
        assert key.count(" ") == 3, key

    # 思路卡：名字必须存在，具体着法必须合法。
    validated_cards = []
    for card in cards:
        name = card["name"]
        if name not in best:
            sys.exit(f"思路卡名字不在 Lichess 数据里：{name}")
        _, pgn, eco, _, key = best[name]
        winner = by_position.get(key)
        if winner is None:
            sys.exit(f"思路卡局面不在资源里：{name}")
        if winner[1] != name:
            sys.exit(f"思路卡局面被别的名字占了：{name} -> {winner[1]}")
        board = chess.Board()
        for token in san_tokens(pgn):
            board.push(board.parse_san(token.replace("!", "").replace("?", "")))

        def check_lines(items, field):
            out = []
            for item in items:
                if isinstance(item, str):
                    out.append({"text": item})
                    continue
                text = item["text"]
                line = item.get("line") or []
                probe = board.copy()
                for san in line:
                    try:
                        probe.push(probe.parse_san(san))
                    except ValueError as exc:
                        sys.exit(f"[{name}] {field} 着法不合法：{san} ({exc})\n  {text}")
                out.append({"text": text, "line": list(line)})
            return out

        ideas = check_lines(card.get("ideas", []), "ideas")
        traps = check_lines(card.get("traps", []), "traps")
        summary = card["summary"].strip()
        if not (20 <= len(summary) <= 40):
            sys.exit(f"[{name}] summary 长度 {len(summary)}，要求 20～40 字：{summary}")
        if not (2 <= len(ideas) <= 3):
            sys.exit(f"[{name}] ideas 需要 2～3 条，当前 {len(ideas)}")
        if len(traps) > 2:
            sys.exit(f"[{name}] traps 最多 2 条")
        if not card.get("sources"):
            sys.exit(f"[{name}] 缺少 sources")
        validated_cards.append(
            {
                "key": key,
                "name": name,
                "eco": eco,
                "summary": summary,
                "ideas": ideas,
                "traps": traps,
                "sources": list(card["sources"]),
            }
        )

    # 同大类的回退卡：优先用大类本身的卡，其次线路最短的那张。
    family_cards = {}
    for card in validated_cards:
        family, variations = split_name(card["name"])
        fid = family_id[family]
        rank = (bool(variations), len(card["name"]))
        prev = family_cards.get(fid)
        if prev is None or rank < prev[0]:
            family_cards[fid] = (rank, card["key"])

    # ------------------------------------------------------------ 写出

    openings_doc = {
        "version": 1,
        "source": {
            "repo": f"https://github.com/{REPO}",
            "commit": COMMIT,
            "license": "CC0-1.0",
        },
        "families": [
            {"id": fid, "en": en, "zh": translate(table, en) or en}
            for fid, en in sorted(families.items())
        ],
        "names": names,
        "positions": positions,
    }
    ideas_doc = {
        "version": 1,
        "selection": "新手（1000～1600 分）最常遇到的 80 个开局/变例，清单和挑选方法见 tools/openings/README.md",
        "cards": validated_cards,
        "familyCards": {fid: pair[1] for fid, pair in sorted(family_cards.items())},
    }

    if not args.check:
        OUT_DIR.mkdir(parents=True, exist_ok=True)
        OUT_OPENINGS.write_text(
            json.dumps(openings_doc, ensure_ascii=False, separators=(",", ":")),
            encoding="utf-8",
        )
        OUT_IDEAS.write_text(
            json.dumps(ideas_doc, ensure_ascii=False, separators=(",", ":")),
            encoding="utf-8",
        )

    # ------------------------------------------------------------ 统计

    family_zh = [f for f in families.values() if translate(table, f)]
    all_segments = set()
    for name in best:
        _, variations = split_name(name)
        all_segments.update(variations)
    seg_zh = [s for s in all_segments if translate(table, s)]

    card_segments = set()
    for card in cards:
        _, variations = split_name(card["name"])
        card_segments.update(variations)

    def pct(a, b):
        return f"{a}/{b} ({100.0 * a / b:.1f}%)" if b else "0/0"

    print(f"开局名字数 {len(names)}，局面数 {len(positions)}，大类数 {len(families)}")
    print(f"大类中文覆盖 {pct(len(family_zh), len(families))}")
    print(f"全部变例片段中文覆盖 {pct(len(seg_zh), len(all_segments))}")
    print(f"思路卡 {len(validated_cards)} 张")
    missing_card_seg = sorted(s for s in card_segments if not translate(table, s))
    if missing_card_seg:
        print("!! 思路卡里有未翻译的变例片段：")
        for s in missing_card_seg:
            print("   ", s)
    no_family = sorted(f for f in families.values() if not translate(table, f))
    if no_family:
        print("!! 未翻译的大类：")
        for f in no_family:
            print("   ", f)
    if collisions:
        print(f"同一局面多个名字 {len(collisions)} 处（已按规则取一个）：")
        for key, ns in list(collisions.items())[:10]:
            print("   ", key, "->", sorted(set(ns)))
    if not args.check:
        print(f"openings.json {OUT_OPENINGS.stat().st_size / 1024:.0f} KB")
        print(f"ideas.json    {OUT_IDEAS.stat().st_size / 1024:.0f} KB")


if __name__ == "__main__":
    main()
