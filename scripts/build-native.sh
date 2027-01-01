#!/bin/sh
# Builds the engine and what connects it to Java for Android. Usage: scripts/build-native.sh [arm64-v8a] [x86_64] [armeabi-v7a]
set -eu
cd "$(dirname "$0")/.."
NDK="${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:-/opt/android-sdk}"/ndk/* | tail -1)}"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$BIN/aarch64-linux-android29-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$BIN/x86_64-linux-android29-clang"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$BIN/armv7a-linux-androideabi29-clang"
[ $# -gt 0 ] || set -- arm64-v8a
for abi in "$@"; do
  case $abi in arm64-v8a) t=aarch64-linux-android;; x86_64) t=x86_64-linux-android;; armeabi-v7a) t=armv7-linux-androideabi;; *) echo "unknown ABI $abi"; exit 1;; esac
  (cd native && cargo build --release --locked --target "$t")
  mkdir -p "app/src/main/jniLibs/$abi"; cp "native/target/$t/release/libtypemore.so" "app/src/main/jniLibs/$abi/"
done
