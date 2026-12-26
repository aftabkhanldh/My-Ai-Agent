#!/usr/bin/env bash
set -euo pipefail

# Rebuilds app/src/main/jniLibs/armeabi-v7a/libsimple.so from official wangfenjin/simple source.
# Requires Android NDK (default: $ANDROID_NDK_HOME or latest installed under $ANDROID_HOME/ndk).

SIMPLE_TAG="${SIMPLE_TAG:-v0.7.1}"
WORK_DIR="${WORK_DIR:-$(mktemp -d)}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
NDK_DIR="${ANDROID_NDK_HOME:-}"

if [ -z "$NDK_DIR" ] && [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/ndk" ]; then
  NDK_DIR="$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
fi

if [ -z "$NDK_DIR" ] || [ ! -f "$NDK_DIR/build/cmake/android.toolchain.cmake" ]; then
  echo "Android NDK not found. Set ANDROID_NDK_HOME or install NDK under ANDROID_HOME/ndk." >&2
  exit 1
fi

echo "Building wangfenjin/simple ($SIMPLE_TAG) for armeabi-v7a using $NDK_DIR"
git clone --depth 1 --branch "$SIMPLE_TAG" https://github.com/wangfenjin/simple.git "$WORK_DIR/simple"

cmake -S "$WORK_DIR/simple" -B "$WORK_DIR/build" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK_DIR/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=armeabi-v7a \
  -DANDROID_PLATFORM=android-21 \
  -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_INSTALL_PREFIX="$WORK_DIR/out" \
  -DSIMPLE_WITH_JIEBA=OFF \
  -DBUILD_TEST_EXAMPLE=OFF \
  -DBUILD_SHELL=OFF

cmake --build "$WORK_DIR/build" --config Release --parallel
cmake --install "$WORK_DIR/build" --config Release

mkdir -p "$ROOT_DIR/app/src/main/jniLibs/armeabi-v7a" "$ROOT_DIR/docs/licenses"
cp "$WORK_DIR/out/bin/libsimple.so" "$ROOT_DIR/app/src/main/jniLibs/armeabi-v7a/libsimple.so"
STRIP_BIN="$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
if [ -x "$STRIP_BIN" ]; then
  "$STRIP_BIN" --strip-unneeded "$ROOT_DIR/app/src/main/jniLibs/armeabi-v7a/libsimple.so"
fi
cp "$WORK_DIR/simple/LICENSE" "$ROOT_DIR/docs/licenses/wangfenjin-simple-LICENSE.txt"

echo "Done: $ROOT_DIR/app/src/main/jniLibs/armeabi-v7a/libsimple.so"
