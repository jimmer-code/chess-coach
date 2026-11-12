#!/usr/bin/env python3
"""检查 zh_names.tsv 里同一个英文名字/术语的中文译法是否一致。

做三件事：
1. 术语核对：片段末尾的术语（Variation / Attack / Gambit / Accepted ...）必须按统一表翻译，
   例如 `Gambit Accepted` 的中文必须以“弃兵接受”结尾；`Deferred`/`Reversed` 中文里习惯前置。
2. 名字核对：同一个名字在不同片段里必须用同一套中文。做法是把英文片段去掉末尾术语后
   当作“名字部分”，若名字 A 是名字 B 的前缀（`Smith` / `Smith-Morra`、`Alekhine` /
   `Alekhine-Chatard`，去掉 Reversed/Delayed 等修饰词后），B 的中文必须包含 A 的中文。
3. 残留核对：中文里不该出现没译出来的英文字母（纯着法片段如 a6、Be7、4. Bg5 除外）。

有任何一条不一致就打印清单并以退出码 1 结束。

用法：
  tools/openings/.venv/bin/python tools/openings/check_terms.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ZH_TSV = HERE / "zh_names.tsv"

# 统一术语表：英文术语 -> 中文（与 zh_names.tsv 新节开头的注释一致）。
TERMS = {
    "Variation": "变例",
    "Variations": "变例",
    "Attack": "攻击",
    "Gambit": "弃兵",
    "Countergambit": "反弃兵",
    "Counterattack": "反击",
    "Defense": "防御",
    "Defenses": "防御",
    "System": "体系",
    "Line": "着法",
    "Opening": "开局",
    "Formation": "阵型",
    "Trap": "陷阱",
    "Transfer": "转移",
    "Accepted": "接受",
    "Declined": "拒绝",
    "Deferred": "延迟",
    "Extension": "延伸",
    "Sideline": "支线",
    "Invitation": "邀请",
    "Hybrid": "混合",
    "Sacrifice": "弃子",
    "Reversed": "反向",
    "Advance": "前进",
    "Exchange": "兑换",
    "Defensive": "防守",
    "Unpin": "解牵制",
    "Folly": "愚行",
    "Mate": "将杀",
    "Connection": "联系",
    "Wall": "墙",
}

# 多词术语：先按整词匹配，再按单字回退。
TERM_PHRASES = {
    "Main Line": "主线",
    "Move Order": "着法顺序",
}

# 这些术语在英文里是后置、在中文里习惯前置（延迟阿列平防御、反向王翼弃兵）。
PREFIX_TERMS = {"Deferred", "Reversed"}

# 名字前面的修饰词，比较名字时先去掉。
MODIFIERS = {
    "Accelerated", "Anti", "Hyperaccelerated", "Neo", "Semi", "Pseudo", "Old", "New",
    "Delayed", "Deferred", "Reversed", "Double", "Immediate", "Improved", "Primitive",
    "Original", "Modern", "Classical", "Closed", "Open", "Early", "Late", "Wild",
}

# 不是人名的形容词/通用词（单独成片段时按整段译，不参与人名比较）。
NON_NAME = {"English", "Closed", "Open", "Positional", "Main", "Simul", "Normal", "Standard"}

# 纯着法片段（允许中文等于英文）。
NOTATION_FULL = re.compile(r"^[.\dhKQRBNa-hx+#Oo\- ]+$")
NOTATION_TOKEN = re.compile(
    r"(\b[KQRBN]?[a-h]?[1-8]?x?[a-h][1-8][+#]?\b|\b[a-h][36]\b|\bO-O(-O)?\b|\b\d+\b)"
)


def load_rows():
    rows = []
    lines = ZH_TSV.read_text(encoding="utf-8").splitlines()
    assert lines[0].split("\t")[:2] == ["english", "chinese"], lines[0]
    for line in lines[1:]:
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("\t")
        rows.append((parts[0].strip(), parts[1].strip() if len(parts) > 1 else ""))
    return rows


def split_tail(english: str):
    """切掉末尾术语，返回 (名字部分, [(英文术语, 中文术语)])。"""
    tail = []
    text = english
    while True:
        hit = None
        for phrase, zh in TERM_PHRASES.items():
            if text == phrase or text.endswith(" " + phrase):
                hit = (phrase, zh)
                break
        if hit:
            text = text[: -len(hit[0])].strip()
            tail.insert(0, hit)
            continue
        words = text.split(" ")
        if words and words[-1] in TERMS:
            tail.insert(0, (words[-1], TERMS[words[-1]]))
            text = " ".join(words[:-1])
            continue
        break
    return text.strip(), tail


def strip_modifiers(head: str):
    words = head.split(" ")
    while words and words[0] in MODIFIERS:
        words.pop(0)
    return " ".join(words)


def main():
    rows = load_rows()
    problems = []

    heads = {}  # 英文名字部分 -> 中文名字部分
    for english, chinese in rows:
        if not chinese:
            problems.append(f"缺中文：{english}")
            continue

        head, tail = split_tail(english)
        plain = chinese.split("（")[0]  # 去掉“俄罗斯防御（彼得罗夫防御）”这种括号说明
        suffix = "".join(zh for term, zh in tail if term not in PREFIX_TERMS)
        prefix = "".join(zh for term, zh in tail if term in PREFIX_TERMS)

        if suffix and not plain.endswith(suffix):
            problems.append(f"术语位置不对：{english} -> {chinese}（应以“{suffix}”结尾）")
        for term, zh in tail:
            if zh not in chinese:
                problems.append(f"术语没按统一表：{english} -> {chinese}（{term} 应为“{zh}”）")

        zh_head = plain
        if suffix and zh_head.endswith(suffix):
            zh_head = zh_head[: -len(suffix)]
        if prefix:
            zh_head = zh_head[len(prefix):] if zh_head.startswith(prefix) else zh_head

        if head and head not in NON_NAME:
            if head in heads and heads[head] != zh_head:
                problems.append(f"同一个名字两种译法：{head} -> {heads[head]} / {zh_head}")
            heads.setdefault(head, zh_head)

        if not NOTATION_FULL.match(english):
            leftover = NOTATION_TOKEN.sub("", chinese)
            if re.search(r"[A-Za-z]", leftover):
                problems.append(f"有没译完的英文：{english} -> {chinese}")
            if chinese == english:
                problems.append(f"没翻译：{english}")

    # 名字扩展一致性：Smith / Smith-Morra、Alekhine / Alekhine-Chatard 等。
    normalized = {k.replace("'s ", " ").replace("'s", ""): v for k, v in heads.items()}
    name_issues = []
    for head, zh in sorted(heads.items()):
        base = strip_modifiers(head)
        if "-" not in base:
            continue
        parts = base.split("-")
        # 逐步去掉最后一节，看是否是已知名字（Smith / Smith-Morra）。
        while len(parts) > 1:
            parts = parts[:-1]
            candidate = "-".join(parts).strip().replace("'s", "")
            if candidate in normalized:
                other = normalized[candidate]
                if other not in zh:
                    name_issues.append(f"{head} -> {zh}（{candidate} 应译作“{other}”）")
                break

    print(f"条目 {len(rows)} 条，名字部分 {len(heads)} 个")
    print(f"术语/残留问题 {len(problems)} 条")
    for p in problems:
        print("   !!", p)
    print(f"名字译法不一致 {len(name_issues)} 条")
    for p in name_issues:
        print("   !!", p)

    if problems or name_issues:
        print("不一致清单如上，请修掉后重跑。")
        return 1
    print("一致：术语、人名/地名译法统一，中文里没有残留英文。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
