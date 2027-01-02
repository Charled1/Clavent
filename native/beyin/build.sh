#!/usr/bin/env bash
# Builds the Blood brain and its bridge. `android` puts the libraries for arm64-v8a into jniLibs (GitHub builds), `host`
# builds them for this Linux machine into build/host, where the :brain tests look for them. `blood` only fetches the compiler.
set -euo pipefail
cd "$(dirname "$0")"
repo=$(cd ../.. && pwd)
version=0.0.24
sum=e17a873659d8efbc8b772a50fdfda5d4caa34918f03d69b7bbc519028aceda94
ndk_version=28.2.13676358
# One pinned release: Blood changes its language between versions.
blood="${BLOOD:-$repo/native/beyin/build/blood/bin/blood}"
if [ ! -x "$blood" ]; then
  mkdir -p build/blood
  file=blood-$version-linux-x86_64.tar.gz
  curl -fsSL --retry 3 -o "build/$file" "https://github.com/anomalyco/blood/releases/download/v$version/$file"
  echo "$sum *build/$file" | sha256sum -c -
  tar xzf "build/$file" -C build/blood
  rm "build/$file"
  # The archive keeps the program at the top.
  [ -d build/blood/bin ] || ln -s . build/blood/bin
fi
if [ "${1:-host}" = blood ]; then exit 0; fi
"$blood" test
case "${1:-host}" in
  host)
    out=build/host
    mkdir -p "$out"
    "$blood" build kopru --emit cdylib -o "$out/libbeyin.so"
    java_home=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
    "${CC:-clang}" -O2 -Wall -Wextra -Wno-unused-parameter -fPIC -shared -I"$java_home/include" -I"$java_home/include/linux" jni.c \
      -L"$out" -lbeyin "-Wl,-rpath,\$ORIGIN" -o "$out/libclavent_brain.so"
    "$blood" build oyun --emit cdylib --emit-header "$out/engine.h" -o "$out/liboyun.so"
    "$blood" build kabuk.main -o "$out/motor"
    MOTOR="$out/motor" python3 deneme/protokol.py
    ;;
  android)
    ndk="$ANDROID_HOME/ndk/$ndk_version"
    if [ ! -d "$ndk" ]; then
      manager=$(ls -d "$ANDROID_HOME"/cmdline-tools/*/bin/sdkmanager | tail -1)
      (yes || true) | "$manager" "ndk;$ndk_version" > /dev/null
    fi
    out="$repo/app/src/main/jniLibs/arm64-v8a"
    mkdir -p "$out"
    ANDROID_NDK_HOME="$ndk" "$blood" build kopru --emit cdylib --target android-arm64 -o "$out/libbeyin.so"
    "$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang" -O2 -Wall -Wextra -Wno-unused-parameter -fPIC -shared jni.c \
      -L"$out" -lbeyin -Wl,-z,max-page-size=16384 -Wl,-soname,libclavent_brain.so -o "$out/libclavent_brain.so"
    # The mini games: Marrow's own Android host and renderer, with our scene as the game.
    mkdir -p build/android
    glue="$ndk/sources/android/native_app_glue"
    ANDROID_NDK_HOME="$ndk" "$blood" build oyun --emit cdylib --emit-header build/android/engine.h --target android-arm64 -o "$out/liboyun.so"
    p=marrow/platform
    "$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang" -std=c17 -O2 -Wall -Wextra -Wno-unused-parameter -fPIC -shared \
      -Ibuild/android -I$p/render -I$p/sound -I$p/save -I"$glue" \
      $p/android/host.c $p/render/render.c $p/sound/sound.c $p/save/save.c oyun_yol.c "$glue/android_native_app_glue.c" \
      -L"$out" -loyun -landroid -laaudio -llog -lEGL -lGLESv3 -lm -u ANativeActivity_onCreate \
      -Wl,-z,max-page-size=16384 -Wl,-soname,libclavent_game.so -o "$out/libclavent_game.so"
    ls -l "$out/libbeyin.so" "$out/libclavent_brain.so" "$out/liboyun.so" "$out/libclavent_game.so"
    ;;
  *) echo "host, android or blood" >&2; exit 2 ;;
esac
