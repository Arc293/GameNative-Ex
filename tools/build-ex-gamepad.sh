#!/usr/bin/env bash
# The stock library lacks the Ex shared-memory JNI entry point.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK directory}"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git clone --quiet --depth 1 --branch release-2.30.12 https://github.com/libsdl-org/SDL.git "$work/sdl"
test "$(git -C "$work/sdl" rev-parse HEAD)" = 8236e01a9f758d15927624925c6043f84d8a261f
ln -s "$work/sdl/include" "$work/SDL2"
cmake -S app/src/main/cpp/evshim -B "$work/shim" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
    -DCMAKE_C_FLAGS="-I$work" -DCMAKE_BUILD_TYPE=Release
cmake --build "$work/shim"
cp "$work/shim/libevshim.so" app/src/main/jniLibs/arm64-v8a/

