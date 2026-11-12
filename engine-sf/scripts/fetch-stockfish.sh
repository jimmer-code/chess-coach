#!/usr/bin/env bash
#
# 下载并校验 Stockfish sf_19 源码和 NNUE 网络文件。
#
# 产物：
#   engine-sf/build-src/stockfish-sf_19.tar.gz          源码压缩包
#   engine-sf/build-src/Stockfish-sf_19/                解压后的源码
#   engine-sf/build-src/Stockfish-sf_19/src/nn-*.nnue   NNUE 网络（编译时由 INCBIN 嵌进二进制）
#
# build-src/ 不进 Git。文件已存在且 SHA-256 一致时直接跳过下载，可反复执行。
#
# 用法：bash engine-sf/scripts/fetch-stockfish.sh

set -euo pipefail

SF_TAG="sf_19"
SF_URL="https://github.com/official-stockfish/Stockfish/archive/refs/tags/${SF_TAG}.tar.gz"
SF_SHA256="519b653d0d1ffb96531d982ccbe5c6a19425e8388e0e3c2f70f34b424ab32d76"

# 网络文件名和下载地址来自 Stockfish 自己的 src/evaluate.h（EvalFileDefaultName）
# 和 scripts/net.sh；文件名前 12 位就是 SHA-256 的前 12 位。
NET_NAME="nn-1a298aa575a0.nnue"
NET_URL="https://tests.stockfishchess.org/api/nn/${NET_NAME}"
NET_SHA256="1a298aa575a085434d29027978dc36867fe9c5bcea9376654b7a8eba1e52dfc2"

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
module_dir="$(dirname "$script_dir")"
build_src="${module_dir}/build-src"
src_dir="${build_src}/Stockfish-${SF_TAG}"
tarball="${build_src}/stockfish-${SF_TAG}.tar.gz"

sha256() {
    if command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | cut -d' ' -f1
    else
        sha256sum "$1" | cut -d' ' -f1
    fi
}

download() { # $1=url $2=目标文件
    echo "下载 $1"
    curl -fsSL --retry 3 --connect-timeout 30 --max-time 600 -o "$2.part" "$1"
    mv "$2.part" "$2"
}

sha_matches() { # $1=文件 $2=期望的 SHA-256
    [ -f "$1" ] && [ "$(sha256 "$1")" = "$2" ]
}

mkdir -p "$build_src"

if sha_matches "$tarball" "$SF_SHA256"; then
    echo "源码包已在且 SHA-256 一致：$tarball"
else
    rm -f "$tarball"
    download "$SF_URL" "$tarball"
    if ! sha_matches "$tarball" "$SF_SHA256"; then
        echo "错误：源码包 SHA-256 不匹配，期望 $SF_SHA256" >&2
        rm -f "$tarball"
        exit 1
    fi
    echo "源码包校验通过"
fi

if [ -f "${src_dir}/src/Makefile" ] && [ -f "${src_dir}/src/evaluate.h" ]; then
    echo "源码已解压：$src_dir"
else
    rm -rf "$src_dir"
    tar xzf "$tarball" -C "$build_src"
    echo "源码解压完成：$src_dir"
fi

net="${src_dir}/src/${NET_NAME}"
if sha_matches "$net" "$NET_SHA256"; then
    echo "NNUE 网络已在且 SHA-256 一致：$net"
else
    rm -f "$net"
    download "$NET_URL" "$net"
    if ! sha_matches "$net" "$NET_SHA256"; then
        echo "错误：NNUE 网络 SHA-256 不匹配，期望 $NET_SHA256" >&2
        rm -f "$net"
        exit 1
    fi
    echo "NNUE 网络校验通过"
fi

echo "完成：Stockfish ${SF_TAG} 源码和网络文件已就绪"
