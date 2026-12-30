#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

TINYASR_SRC="${TINYASR_SRC:-/root/tinyasr-src}"
NDK_ROOT="${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-/opt/android-sdk-custom/android-sdk/ndk/27.0.12077973}}"
NDK_BIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
CLANGXX="$NDK_BIN/aarch64-linux-android24-clang++"
STRIP="$NDK_BIN/llvm-strip"

JNI_CPP="$REPO_ROOT/app/src/main/cpp/tinyasr_jni.cpp"
OUT_DIR="$REPO_ROOT/app/src/main/jniLibs/arm64-v8a"
OUT_SO="$OUT_DIR/libtinyasr_jni.so"

if [[ ! -f "$TINYASR_SRC/Cargo.toml" ]]; then
    echo "Error: TinyASR source not found at $TINYASR_SRC" >&2
    exit 1
fi
if [[ ! -f "$TINYASR_SRC/include/tinyasr.h" ]]; then
    echo "Error: tinyasr.h not found at $TINYASR_SRC/include/tinyasr.h" >&2
    exit 1
fi
if [[ ! -x "$CLANGXX" ]]; then
    echo "Error: NDK clang++ not found or not executable at $CLANGXX" >&2
    exit 1
fi

echo "==> Building libtinyasr.a (aarch64-linux-android, --release, --features c-api)"
(
    cd "$TINYASR_SRC"
    cargo build --release --features c-api --target aarch64-linux-android
)

LIB_A="$TINYASR_SRC/target/aarch64-linux-android/release/libtinyasr.a"
if [[ ! -f "$LIB_A" ]]; then
    echo "Error: Expected static library missing at $LIB_A" >&2
    exit 1
fi

mkdir -p "$OUT_DIR"

echo "==> Linking $OUT_SO with 16 KB page alignment"
"$CLANGXX" \
    -std=c++17 \
    -O3 \
    -fPIC \
    -shared \
    -static-libstdc++ \
    -I"$TINYASR_SRC/include" \
    -Wl,-z,max-page-size=16384 \
    -Wl,-soname,libtinyasr_jni.so \
    "$JNI_CPP" \
    "$LIB_A" \
    -llog -ldl -lm \
    -o "$OUT_SO"

if [[ -x "$STRIP" ]]; then
    "$STRIP" --strip-unneeded "$OUT_SO"
fi

if command -v readelf >/dev/null 2>&1; then
    echo "==> Verifying ELF LOAD alignment (expect 0x4000 = 16384):"
    readelf -l "$OUT_SO" | grep -A1 "LOAD"
fi

ls -lh "$OUT_SO"
