#!/usr/bin/env python3
"""列出 Lichess 开局名里还没有中文译名的变例片段。

输入：cache/{a..e}.tsv（与 build.py 同一 commit）、zh_names.tsv
输出：cache/missing.txt，每行一个片段，按英文字母序（不区分大小写，相同时按原样）。
同时打印统计（总数 / 已译 / 缺失）。

用法：
  tools/openings/.venv/bin/python tools/openings/missing_segments.py
  tools/openings/.venv/bin/python tools/openings/missing_segments.py --quiet   # 只写文件
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import build  # noqa: E402  （同目录脚本，复用解析和译名表逻辑）


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--quiet", action="store_true", help="只写文件，不打印明细")
    args = ap.parse_args()

    table, _ = build.load_translations()
    rows = build.read_rows()

    all_segments = set()
    families = set()
    for _, name, _ in rows:
        family, variations = build.split_name(name)
        families.add(family)
        all_segments.update(variations)

    missing = sorted(
        (s for s in all_segments if not build.translate(table, s)),
        key=lambda s: (s.lower(), s),
    )
    missing_family = sorted(f for f in families if not build.translate(table, f))

    out = build.CACHE / "missing.txt"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(missing) + ("\n" if missing else ""), encoding="utf-8")

    print(f"变例片段 {len(all_segments)} 个，已译 {len(all_segments) - len(missing)} 个，"
          f"缺译名 {len(missing)} 个 -> {out}")
    print(f"大类 {len(families)} 个，缺译名 {len(missing_family)} 个")
    if missing_family:
        for f in missing_family:
            print("   ", f)
    if not args.quiet:
        for s in missing:
            print(s)


if __name__ == "__main__":
    main()
