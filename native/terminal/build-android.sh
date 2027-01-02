#!/usr/bin/env bash
# The hidden terminal for arm64-v8a into jniLibs (GitHub builds). A program with a library's name: Android only lets an
# app start programs from its own library folder.
set -euo pipefail
cd "$(dirname "$0")"
repo=$(cd ../.. && pwd)
target=aarch64-linux-android
rust_version=1.100.1
ndk="$ANDROID_HOME/ndk/28.2.13676358"
rustup toolchain install "$rust_version" --profile minimal --target "$target"
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/${target}29-clang" \
  RUSTFLAGS="-Clink-arg=-Wl,-z,max-page-size=16384 --remap-path-prefix=$repo=/clavent" \
  cargo "+$rust_version" build --release --locked --target "$target"
out="$repo/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
cp "target/$target/release/clavent-terminal" "$out/libclavent_terminal.so"
size=$(stat -c %s "$out/libclavent_terminal.so")
echo "hidden terminal: $size bytes"
[ "$size" -lt 1048576 ] || { echo "the hidden terminal must stay under 1 MB" >&2; exit 1; }
