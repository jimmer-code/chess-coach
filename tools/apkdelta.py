#!/usr/bin/env python3
"""Chessy 增量更新包：生成 / 还原（还原端的 Kotlin 实现在 app/.../update/ApkDelta.kt，格式见那里）。

  apkdelta.py make  OLD.apk NEW.apk OUT.delta    生成，并立刻自检还原结果和 NEW.apk 字节一致
  apkdelta.py apply OLD.apk IN.delta OUT.apk     还原（调试用）

思路：逐个 zip 条目比较压缩后的原始字节，一样就"从旧 APK 抄"，其余（变了的条目、本地文件头、
签名块、中央目录）照写。只用标准库。
"""
import gzip
import hashlib
import struct
import sys
import zipfile

MAGIC = b"CHDELTA1"


def entry_ranges(path):
    """[(name, data_offset, data_len, sha256)]，按在文件里的位置排序。"""
    out = []
    with open(path, "rb") as f, zipfile.ZipFile(path) as z:
        for i in z.infolist():
            f.seek(i.header_offset)
            h = f.read(30)
            if h[:4] != b"PK\x03\x04":
                raise ValueError(f"bad local header: {i.filename}")
            n, e = struct.unpack("<HH", h[26:30])
            off = i.header_offset + 30 + n + e
            f.seek(off)
            data = f.read(i.compress_size)
            out.append((i.filename, off, i.compress_size, hashlib.sha256(data).digest()))
    return sorted(out, key=lambda r: r[1])


def make(old_path, new_path, out_path):
    old = {name: (off, ln, h) for name, off, ln, h in entry_ranges(old_path)}
    by_hash = {(h, ln): off for off, ln, h in old.values()}
    new_bytes = open(new_path, "rb").read()
    ops = []  # ("C", off, len) | ("D", start, end)

    def lit(a, b):
        if a >= b:
            return
        if ops and ops[-1][0] == "D" and ops[-1][2] == a:
            ops[-1] = ("D", ops[-1][1], b)
        else:
            ops.append(("D", a, b))

    def copy(off, ln):
        if ops and ops[-1][0] == "C" and ops[-1][1] + ops[-1][2] == off:
            ops[-1] = ("C", ops[-1][1], ops[-1][2] + ln)
        else:
            ops.append(("C", off, ln))

    pos = 0
    for name, off, ln, h in entry_ranges(new_path):
        src = old.get(name)
        src_off = src[0] if src and src[1] == ln and src[2] == h else by_hash.get((h, ln))
        if ln < 4096 or src_off is None:
            continue
        lit(pos, off)
        copy(src_off, ln)
        pos = off + ln
    lit(pos, len(new_bytes))

    with gzip.open(out_path, "wb", compresslevel=9) as g:
        g.write(MAGIC + struct.pack(">Q", len(new_bytes)))
        for op in ops:
            if op[0] == "C":
                g.write(b"C" + struct.pack(">QQ", op[1], op[2]))
            else:
                a, b = op[1], op[2]
                while a < b:
                    c = min(b, a + 0xFFFFFFF0)
                    g.write(b"D" + struct.pack(">I", c - a) + new_bytes[a:c])
                    a = c
        g.write(b"E")

    rebuilt = apply_bytes(open(old_path, "rb").read(), out_path)
    if rebuilt != new_bytes:
        raise SystemExit("self-check failed: rebuilt APK differs")
    copied = sum(op[2] for op in ops if op[0] == "C")
    return copied, len(new_bytes)


def apply_bytes(old_bytes, delta_path):
    out = bytearray()
    with gzip.open(delta_path, "rb") as g:
        if g.read(8) != MAGIC:
            raise ValueError("bad magic")
        (size,) = struct.unpack(">Q", g.read(8))
        while True:
            op = g.read(1)
            if op == b"C":
                off, ln = struct.unpack(">QQ", g.read(16))
                out += old_bytes[off:off + ln]
            elif op == b"D":
                (ln,) = struct.unpack(">I", g.read(4))
                out += g.read(ln)
            elif op == b"E":
                break
            else:
                raise ValueError(f"bad op {op!r}")
    if len(out) != size:
        raise ValueError("size mismatch")
    return bytes(out)


def main():
    if len(sys.argv) == 5 and sys.argv[1] == "make":
        copied, total = make(*sys.argv[2:5])
        import os
        print(f"delta {os.path.getsize(sys.argv[4])} bytes; reused {copied}/{total} bytes from old APK")
    elif len(sys.argv) == 5 and sys.argv[1] == "apply":
        open(sys.argv[4], "wb").write(apply_bytes(open(sys.argv[2], "rb").read(), sys.argv[3]))
    else:
        raise SystemExit(__doc__)


if __name__ == "__main__":
    main()
