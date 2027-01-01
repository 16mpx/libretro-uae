#!/bin/bash
# Builds the PUAE core for 64-bit Android and puts it where the app picks it up.
# Usage: ANDROID_HOME=/path/to/sdk ./buildcore.sh [arm64-v8a] [x86_64]
set -e
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(dirname "$HERE")
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
NDK=${ANDROID_NDK:-$SDK/ndk/28.2.13676358}
case $(uname -s) in Darwin) HOST=darwin-x86_64;; *) HOST=linux-x86_64;; esac
L=$NDK/toolchains/llvm/prebuilt/$HOST/bin
API=23
[ -x "$L/clang" ] || { echo "Android NDK not found at $NDK. Set ANDROID_NDK."; exit 1; }

build() {
  local abi=$1 tgt cpu=
  case $abi in
    arm64-v8a) tgt=aarch64-linux-android; cpu="-march=armv8-a";;
    x86_64) tgt=x86_64-linux-android;;   # only for testing in an emulator on a PC
    *) echo "$abi is not a 64-bit Android processor type. Use arm64-v8a."; return 1;;
  esac
  local S=$HERE/build-core/$abi
  mkdir -p "$S"
  # the core's makefile builds inside its own folder, so give each processor a copy
  tar -C "$ROOT" -c --exclude=./android --exclude=./build --exclude=./.git . | tar -x -C "$S"
  echo "Building $abi (log: $S/core.log)"
  make -C "$S" -j"$(getconf _NPROCESSORS_ONLN)" platform=unix GIT_VERSION="" \
    CC="$L/clang --target=$tgt$API" CXX="$L/clang++ --target=$tgt$API" \
    PLATFLAGS="-DANDROID $cpu -fno-strict-aliasing -Wno-everything" \
    LDFLAGS="-lm -ldl -llog -Wl,--no-undefined -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-soname,libpuae.so" \
    >"$S/core.log" 2>&1 || { grep -E 'error|undefined' "$S/core.log" | head -40; return 1; }
  local OUT=$HERE/app/src/main/jniLibs/$abi
  mkdir -p "$OUT"
  "$L/llvm-strip" --strip-unneeded -o "$OUT/libpuae.so" "$S/puae_libretro.so"
  ls -l "$OUT/libpuae.so"
}

[ $# -gt 0 ] || set -- arm64-v8a
for a in "$@"; do build "$a"; done
