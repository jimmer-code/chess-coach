#!/usr/bin/env python3
"""生成 Maia-3 对齐验证数据（engine-maia/src/test/resources/）。

用官方 PyTorch 79M 权重（不是 ONNX）跑参考输出：

- maia_golden.json：≥40 个局面，每条含 history FEN 列表、合法着法、双方 Elo、
  前 10 个着法及概率（合法着法上 softmax 归一）、WDL（轮走方视角 win/draw/loss）。
- maia_encoder_cases.json：若干条编码后输入张量（64×96，展平），用于逐元素核对
  Kotlin 编码器。

依赖（tools/.venv，见 .gitignore）：
    uv venv tools/.venv --python 3.13
    uv pip install --python tools/.venv/bin/python -e tools/maia3-src onnx onnxruntime socksio
其中 tools/maia3-src 是 https://github.com/CSSLab/maia3 的 clone（参考实现，AGPL-3.0）。

用法：
    tools/.venv/bin/python tools/gen_golden.py
"""
import json
import sys
from collections import deque
from pathlib import Path

import chess
import torch

TOOLS = Path(__file__).resolve().parent
sys.path.insert(0, str(TOOLS / "maia3-src"))

from maia3.dataset import (  # noqa: E402
    get_historical_tokens,
    get_legal_moves_mask,
    tokenize_board,
)
from maia3.model_registry import resolve_model_spec  # noqa: E402
from maia3.uci import load_model, parse_args  # noqa: E402
from maia3.utils import get_all_possible_moves, mirror_move  # noqa: E402

OUT_GOLDEN = TOOLS.parent / "src" / "test" / "resources" / "maia_golden.json"
OUT_ENCODER = TOOLS.parent / "src" / "test" / "resources" / "maia_encoder_cases.json"
CHECKPOINT = Path.home() / ".cache" / "huggingface" / "hub" / (
    "models--UofTCSSLab--Maia3-79M") / "snapshots"

STARTPOS = chess.Board().fen()


def play(fen_or_moves):
    """接受着法列表（从 startpos 出发）或 (fen, moves)，返回逐局面 FEN 历史。"""
    if isinstance(fen_or_moves, tuple):
        board = chess.Board(fen_or_moves[0])
        moves = fen_or_moves[1]
    else:
        board = chess.Board()
        moves = fen_or_moves
    fens = [board.fen()]
    for m in moves:
        board.push(chess.Move.from_uci(m))
        fens.append(board.fen())
    return fens


def case(id_, label, fens, self_elo, oppo_elo):
    if isinstance(fens, str):
        fens = [fens]
    return {"id": id_, "label": label, "history": fens,
            "selfElo": self_elo, "oppoElo": oppo_elo}


CASES = [
    # 开局早期（历史不足 8 帧，走官方 padding 路径）+ 各种 Elo
    case("startpos", "opening-short-history", STARTPOS, 1500, 1500),
    case("after-e4", "opening-short-history", play(["e2e4"]), 800, 800),
    case("after-e4-e5", "opening-short-history", play(["e2e4", "e7e5"]), 2200, 2200),
    case("after-d4-d5-c4", "opening-short-history",
         play(["d2d4", "d7d5", "c2c4"]), 1100, 1500),
    case("after-e4-c5", "opening-short-history", play(["e2e4", "c7c5"]), 1900, 1900),
    case("after-d4-nf6", "opening-short-history", play(["d2d4", "g8f6"]), 800, 1100),
    case("after-e4-e6", "opening-short-history", play(["e2e4", "e7e6"]), 1500, 800),

    # 完整历史的开局主线（≥8 帧）
    case("italian", "opening", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"]), 1100, 1100),
    case("italian-black", "opening", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "d2d3"]), 1500, 1100),
    case("sicilian-najdorf", "opening", play(
        ["e2e4", "c7c5", "g1f3", "d7d6", "d2d4", "c5d4", "f3d4", "g8f6",
         "b1c3", "a7a6"]), 1900, 1900),
    case("french-winawer", "opening", play(
        ["e2e4", "e7e6", "d2d4", "d7d5", "b1c3", "f8b4", "e4e5", "c7c5"]), 1500, 1500),
    case("caro-kann", "opening", play(
        ["e2e4", "c7c6", "d2d4", "d7d5", "b1c3", "d5e4", "c3e4", "c8f5"]), 800, 800),
    case("london", "opening", play(
        ["d2d4", "d7d5", "c1f4", "g8f6", "e2e3", "c7c5", "c2c3", "b8c6"]), 1200, 900),
    case("kid", "opening", play(
        ["d2d4", "g8f6", "c2c4", "g7g6", "b1c3", "f8g7", "e2e4", "d7d6",
         "g1f3", "e8g8"]), 2200, 2200),
    case("qgd", "opening", play(
        ["d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6", "c1g5", "f8e7",
         "e2e3", "e8g8"]), 1900, 1600),
    case("ruy", "opening", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "f1b5", "a7a6", "b5a4", "g8f6",
         "e1g1", "f8e7"]), 1500, 1900),
    case("scotch", "opening", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "d2d4", "e5d4", "f3d4", "g8f6",
         "d4c6", "b7c6"]), 1100, 1100),
    case("evans", "opening", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "b2b4", "c5b4",
         "c2c3", "b4a5"]), 900, 2200),

    # 中局（含保留易位权的局面，黑白双方轮走都有）
    case("castle-rights-w", "middlegame-castling",
         "r3k2r/pppbqppp/2n1bn2/3pp3/3PP3/2N1BN2/PPPBQPPP/R3K2R w KQkq - 6 8",
         1500, 1500),
    case("castle-rights-b", "middlegame-castling",
         "r3k2r/pppbqppp/2n1bn2/3pp3/3PP3/2N1BN2/PPPBQPPP/R3K2R b KQkq - 6 8",
         1500, 1500),
    case("castle-future-b", "middlegame-castling", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "f1b5", "g8f6", "d2d3"])[2:], 1100, 1500),
    case("italian-mid", "middlegame", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "c2c3", "g8f6",
         "d2d4", "e5d4", "c3d4", "c5b4", "b1c3"]), 1500, 1500),
    case("sicilian-mid", "middlegame", play(
        ["e2e4", "c7c5", "g1f3", "d7d6", "d2d4", "c5d4", "f3d4", "g8f6",
         "b1c3", "a7a6", "c1e3", "e7e5", "d4b3", "c8e6", "f2f3"]), 1900, 1900),
    case("king-attack", "middlegame",
         "r1bq1rk1/ppp2ppp/2n2n2/3p4/2BPp3/2N1PN2/PP3PPP/R1BQ1RK1 w - - 0 9",
         1500, 800),
    case("fried-liver", "middlegame",
         "r1bq1b1r/ppp2Npp/2n2n2/3Np3/2B1P3/8/PPPP1PPP/RNBQK2R b KQkq - 0 6",
         1100, 1100),
    case("sharp-isolated", "middlegame",
         "r2q1rk1/pp1bppbp/2np1np1/8/3NP3/2N1BP2/PPPQ2PP/R3KB1R w KQ - 4 9",
         1900, 2200),
    case("closed-spanish", "middlegame", play(
        ["e2e4", "e7e5", "g1f3", "b8c6", "f1b5", "a7a6", "b5a4", "g8f6",
         "e1g1", "f8e7", "f1e1", "b7b5", "a4b3", "d7d6", "c2c3", "e8g8",
         "h2h3", "c6b8", "d2d4", "b8d7"]), 2200, 1900),
    case("benoni-mid", "middlegame", play(
        ["d2d4", "g8f6", "c2c4", "c7c5", "d4d5", "e7e6", "b1c3", "e6d5",
         "c4d5", "d7d6", "e2e4", "g7g6", "g1f3", "f8g7", "f1e2", "e8g8"]), 1500, 1100),

    # 吃过路兵（确有合法 ep 着法的局面）
    case("en-passant-w", "en-passant",
         "rnbqkbnr/ppp1pppp/8/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3",
         1500, 1500),
    case("en-passant-b", "en-passant",
         "rnbqkbnr/pppp1ppp/8/8/3pP3/8/PPP2PPP/RNBQKBNR b KQkq e3 0 3",
         1500, 1500),

    # 升变（黑白两个方向）
    case("promotion-w", "promotion", "8/P6k/8/8/8/8/6Kp/8 w - - 0 1", 1500, 1500),
    case("promotion-b", "promotion", "8/P6k/8/8/8/8/6Kp/8 b - - 0 1", 1500, 1500),
    case("promotion-w2", "promotion", "1r2r3/2P5/8/8/7k/8/6K1/8 w - - 0 1", 1900, 900),
    case("promotion-mid", "promotion", play(
        ["e2e4", "d7d5", "e4d5", "d8d5", "b1c3", "d5d8", "d2d4", "c8g4",
         "f2f3", "g4f5", "g2g4", "f5g6", "h2h4", "h7h5", "g4h5", "g6h5",
         "c1f4", "h5g6", "h4h5", "g6h5", "d1d2", "h5g6", "e1c1", "g6h5",
         "f4g5", "f7f6", "g5f4", "h5g6", "d4d5", "c7c5", "d5c6", "b8c6",
         "c6c7", "a8d8", "d2d8", "h8d8", "c7b8q"])[-3:], 1500, 1500),

    # 残局
    case("kpk", "endgame", "8/8/4k3/4p3/4K3/8/8/8 w - - 0 1", 800, 800),
    case("kpk-b", "endgame", "8/8/4k3/4p3/4K3/8/8/8 b - - 0 1", 2200, 2200),
    case("rook-end", "endgame", "8/8/8/5k2/R7/6K1/5P2/8 w - - 0 1", 1100, 1100),
    case("rook-end-b", "endgame", "8/8/8/5k2/R7/6K1/5P2/8 b - - 0 1", 1900, 1500),
    case("queen-end", "endgame", "8/5k2/8/4Q3/8/4K3/8/8 w - - 0 1", 1500, 1500),
    case("lucena-like", "endgame", "1K6/1P1k4/8/8/8/8/r7/2R5 w - - 0 1", 1900, 1900),
    case("pawn-race", "endgame", "8/8/1k6/8/8/1K6/5P2/8 w - - 0 1", 800, 2200),
    case("bishop-pawns", "endgame", "8/2k5/8/2B2p2/5p2/8/5K2/8 w - - 0 1", 1500, 1900),
]

# 编码器逐元素核对用例（覆盖单帧/短历史/黑方视角/特殊局面）
ENCODER_CASE_IDS = ["startpos", "after-e4", "sicilian-najdorf",
                    "en-passant-w", "promotion-b", "castle-rights-b"]


def build_model():
    ckpt = None
    if CHECKPOINT.is_dir():
        snaps = sorted(CHECKPOINT.iterdir())
        for s in snaps:
            p = s / "maia3-79m.pt"
            if p.exists():
                ckpt = str(p)
    if ckpt is None:
        # 让官方 registry 自己下载
        args = parse_args(["--model", "maia3-79m", "--device", "cpu", "--no-use-amp"])
        spec = resolve_model_spec("maia3-79m")
        from maia3.model_registry import resolve_checkpoint_path
        ckpt = resolve_checkpoint_path(spec)
    else:
        args = parse_args(["--model", "maia3-79m", "--checkpoint-path", ckpt,
                           "--device", "cpu", "--no-use-amp"])
    return load_model(args), args


def history_tensor(history_fens, cfg):
    hist = deque(maxlen=cfg.history)
    for fen in history_fens:
        hist.append(tokenize_board(chess.Board(fen)))
    return get_historical_tokens(hist, cfg, 0.0, 0.0, 0.0, 0.0)


def main():
    torch.manual_seed(0)
    model, cfg = build_model()
    all_moves = get_all_possible_moves()
    all_moves_dict = {m: i for i, m in enumerate(all_moves)}

    golden = {"model": "maia3-79m-pytorch-fp32", "format": 1, "cases": []}
    encoder_out = {"format": 1, "historyLen": 8, "cases": []}

    for c in CASES:
        history = c["history"]
        board = chess.Board(history[-1])
        legal = sorted(m.uci() for m in board.legal_moves)
        assert legal, f"{c['id']} 没有合法着法"

        tok = history_tensor(history, cfg)
        with torch.no_grad():
            logits_move, logits_value, _ = model(
                tok.unsqueeze(0),
                torch.tensor([c["selfElo"]], dtype=torch.long),
                torch.tensor([c["oppoElo"]], dtype=torch.long),
            )

        mask = get_legal_moves_mask(board, all_moves_dict)
        logits = logits_move[0].float().masked_fill(~mask, float("-inf"))
        probs = torch.softmax(logits, dim=-1)
        k = min(10, len(legal))
        top_probs, top_idx = torch.topk(probs, k=k)
        top_moves = []
        for p, i in zip(top_probs.tolist(), top_idx.tolist()):
            uci = all_moves[i]
            if board.turn == chess.BLACK:
                uci = mirror_move(uci)
            top_moves.append({"uci": uci, "prob": p})

        loss, draw, win = torch.softmax(logits_value[0].float(), dim=-1).tolist()

        golden["cases"].append({
            "id": c["id"],
            "label": c["label"],
            "history": history,
            "legalMoves": legal,
            "selfElo": c["selfElo"],
            "oppoElo": c["oppoElo"],
            "topMoves": top_moves,
            "win": win, "draw": draw, "loss": loss,
        })

        if c["id"] in ENCODER_CASE_IDS:
            encoder_out["cases"].append({
                "id": c["id"],
                "history": history,
                "selfElo": c["selfElo"],
                "oppoElo": c["oppoElo"],
                "tensor96": tok[:, :96].reshape(-1).tolist(),
                "tokens12": tokenize_board(board).reshape(-1).tolist(),
            })
        print(f"{c['id']:<18} {c['label']:<24} top1={top_moves[0]['uci']} "
              f"p={top_moves[0]['prob']:.3f} wdl=({win:.2f},{draw:.2f},{loss:.2f})")

    OUT_GOLDEN.parent.mkdir(parents=True, exist_ok=True)
    OUT_GOLDEN.write_text(json.dumps(golden, separators=(",", ":")))
    OUT_ENCODER.write_text(json.dumps(encoder_out, separators=(",", ":")))
    print(f"wrote {OUT_GOLDEN} ({OUT_GOLDEN.stat().st_size} bytes, "
          f"{len(golden['cases'])} cases)")
    print(f"wrote {OUT_ENCODER} ({OUT_ENCODER.stat().st_size} bytes, "
          f"{len(encoder_out['cases'])} cases)")


if __name__ == "__main__":
    main()
