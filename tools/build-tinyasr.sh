#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

WORK_DIR="${TINYASR_WORK_DIR:-$REPO_ROOT/app/build/tinyasr}"
export TINYASR_WORK_DIR="$WORK_DIR"

SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [[ -z "$SDK_ROOT" && -f "$REPO_ROOT/local.properties" ]]; then
    SDK_ROOT="$(sed -n 's/^sdk.dir=//p' "$REPO_ROOT/local.properties" | head -n 1)"
fi
if [[ -z "$SDK_ROOT" && -d "/opt/android-sdk-custom/android-sdk" ]]; then
    SDK_ROOT="/opt/android-sdk-custom/android-sdk"
fi
NDK_ROOT="${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-$SDK_ROOT/ndk/27.0.12077973}}"

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
HOST_ARCH="$(uname -m)"
if [[ "$HOST_OS" == "linux" && -d "$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin" ]]; then
    NDK_BIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
elif [[ "$HOST_OS" == "linux" && -d "$NDK_ROOT/toolchains/llvm/prebuilt/linux-$HOST_ARCH/bin" ]]; then
    NDK_BIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-$HOST_ARCH/bin"
else
    NDK_BIN="$(find "$NDK_ROOT/toolchains/llvm/prebuilt" -maxdepth 2 -name bin -type d | head -n 1)"
fi

CLANGXX="$NDK_BIN/aarch64-linux-android24-clang++"
STRIP="$NDK_BIN/llvm-strip"
READELF="$NDK_BIN/llvm-readelf"
NM="$NDK_BIN/llvm-nm"

JNI_CPP="$REPO_ROOT/app/src/main/cpp/tinyasr_jni.cpp"
OUT_DIR="$WORK_DIR/jniLibs/arm64-v8a"
OUT_SO="$OUT_DIR/libtinyasr_jni.so"

if [[ ! -x "$CLANGXX" ]]; then
    echo "Error: NDK clang++ not found or not executable at $CLANGXX" >&2
    exit 1
fi

export PATH="$HOME/.cargo/bin:$PATH"
if ! command -v cargo >/dev/null 2>&1; then
    echo "Error: cargo not found on PATH" >&2
    exit 1
fi

echo "==> Preparing and verifying pinned TinyASR sources in $WORK_DIR/source"
python3 "$REPO_ROOT/tools/tinyasr/prepare.py"

echo "==> Building libtinyasr.a (aarch64-linux-android, --release, --features c-api)"
CARGO_PROFILE_RELEASE_LTO=fat \
RUSTFLAGS="-C relocation-model=pic --remap-path-prefix=$WORK_DIR=." \
cargo build \
    --manifest-path "$WORK_DIR/source/Cargo.toml" \
    --target-dir "$WORK_DIR/target" \
    --offline \
    --release \
    --features c-api \
    --target aarch64-linux-android

LIB_A="$WORK_DIR/target/aarch64-linux-android/release/libtinyasr.a"
if [[ ! -f "$LIB_A" ]]; then
    echo "Error: Expected static library missing at $LIB_A" >&2
    exit 1
fi

mkdir -p "$OUT_DIR"

echo "==> Linking $OUT_SO with 16 KB page alignment"
"$CLANGXX" \
    -std=c++17 \
    "-ffile-prefix-map=$REPO_ROOT=." \
    -O3 \
    -fPIC \
    -shared \
    -static-libstdc++ \
    -ffunction-sections \
    -fdata-sections \
    -fvisibility=hidden \
    -fvisibility-inlines-hidden \
    -I"$WORK_DIR/source/include" \
    -Wl,-z,max-page-size=16384,--exclude-libs,ALL,--gc-sections,--icf=safe,--no-undefined,-soname,libtinyasr_jni.so \
    "$JNI_CPP" \
    "$LIB_A" \
    -llog -ldl -lm \
    -o "$OUT_SO"

if [[ -x "$STRIP" ]]; then
    "$STRIP" --strip-unneeded "$OUT_SO"
fi

if [[ -x "$READELF" ]]; then
    echo "==> Verifying 16 KB ELF LOAD alignment (0x4000)"
    "$READELF" -lW "$OUT_SO" | awk '$1 == "LOAD" {count++; if ($NF != "0x4000") exit 1} END {if (!count) exit 1}'
fi

if [[ -x "$NM" ]]; then
    echo "==> Verifying exported JNI symbols"
    SYMBOLS="$("$NM" -D --defined-only "$OUT_SO" | awk '{print $NF}')"
    for method in getModelLanguages transcribe sessionCreate sessionPush sessionFinish sessionFree; do
        grep -Fx "Java_com_typeassist_app_voice_TinyAsrNative_${method}" <<< "$SYMBOLS" >/dev/null
    done
fi

ls -lh "$OUT_SO"
