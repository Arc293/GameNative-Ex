#!/usr/bin/env bash
# Rebuild the Vulkan probe independently of upstream's prebuilt Winlator library.
# Pass --tests to also build the ARM64 native regression executable.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:-$HOME/Android/Sdk/ndk/27.3.13750724}"
case "$(uname -s)" in
    Darwin) HOST_TAG=darwin-x86_64 ;;
    Linux) HOST_TAG=linux-x86_64 ;;
    *) echo "Unsupported native build host" >&2; exit 1 ;;
esac
case "${1:-}" in
    ""|--tests) ;;
    *) echo "Usage: $0 [--tests]" >&2; exit 1 ;;
esac
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
SOURCE="$ROOT/app/src/main/cpp/winlator/gpu_helper.c"

build_abi() {
    local compiler="$1" abi="$2"
    local output="$ROOT/app/src/main/jniLibs/$abi/libgamenative_gpu.so"
    mkdir -p "$(dirname "$output")"
    "$TOOLCHAIN/$compiler" -O2 -Wall -Wextra -Werror -fPIC -shared "$SOURCE" \
        -Wl,-soname,libgamenative_gpu.so -Wl,-z,max-page-size=16384 \
        -Wl,--no-undefined -llog -ldl -o "$output"
    "$TOOLCHAIN/llvm-strip" --strip-unneeded "$output"
    echo "Built $output"
}

build_abi aarch64-linux-android26-clang arm64-v8a
build_abi armv7a-linux-androideabi26-clang armeabi-v7a

if [[ "${1:-}" == --tests ]]; then
    OUTPUT="$ROOT/app/build/gpu-helper-tests"
    mkdir -p "$OUTPUT"
    "$TOOLCHAIN/aarch64-linux-android26-clang" -O2 -Wall -Wextra -Werror \
        "$SOURCE" "$ROOT/app/src/test/cpp/gpu_helper_test.c" \
        -Wl,--wrap=dlopen -Wl,--wrap=dlsym -Wl,--wrap=dlclose \
        -llog -ldl -o "$OUTPUT/gpu-helper-tests"
    echo "Native tests: $OUTPUT/gpu-helper-tests (run on Android ARM64)"
fi
