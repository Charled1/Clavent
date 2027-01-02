#!/usr/bin/env bash
# Runs Blood in one of the packages here: `bash pc/blood.sh guests test`, `bash pc/blood.sh guests build -o build/guests`.
# Linux takes the pinned compiler native/beyin/build.sh downloads. Windows needs BLOOD_HOME (the unpacked release 0.0.24),
# the Android NDK and MinGW-w64, because Visual Studio is not required.
set -euo pipefail
cd "$(dirname "$0")"
package=$1; shift
mkdir -p build
# Blood's own window packages, at the commit of release 0.0.24 (ADR-0138). Every package here needs them, because they are
# members of the workspace.
BLOOD_SOURCE=41b020de0f8213cccfbd1d538d937ca0eb4b9c1a
if [ "$(cat pkg/.commit 2> /dev/null)" != "$BLOOD_SOURCE $(cksum < blood-ui.patch)" ]; then
  rm -rf build/source pkg
  git init -q build/source
  git -C build/source fetch -q --depth 1 --filter=blob:none https://github.com/anomalyco/blood.git "$BLOOD_SOURCE"
  git -C build/source -c core.longpaths=true -c core.autocrlf=false archive FETCH_HEAD pkg/{abi,color,gpu,motion,ui,verify} LICENSE | tar -x
  mv LICENSE pkg/LICENSE
  rm -rf build/source
  # What we had to change in them, and why, stands in the patch itself.
  patch -s -p1 -d pkg < blood-ui.patch
  echo "$BLOOD_SOURCE $(cksum < blood-ui.patch)" > pkg/.commit
fi
case "$(uname -s)" in
  MINGW*|MSYS*)
    lack() { printf '%s\n' "$@" >&2; exit 1; }
    [ -n "${BLOOD_HOME:-}" ] || lack "Set BLOOD_HOME to the folder of Blood 0.0.24."
    blood="$(cygpath -u "$BLOOD_HOME")/bin/blood.exe"
    : "${NDK_VERSION:=28.2.13676358}"
    export ANDROID_NDK_HOME="$(cygpath -m "${ANDROID_HOME:-$HOME/Android/Sdk}")/ndk/$NDK_VERSION"
    NDK=$ANDROID_NDK_HOME
    . windows/link.sh
    # Outside the package and short: Windows cuts long paths.
    : "${BLOOD_CACHE_DIR:=$(cygpath -m "${LOCALAPPDATA:-$TEMP}")/cvb}"
    export BLOOD_CACHE_DIR
    mkdir -p "$BLOOD_CACHE_DIR"
    if [ "$package" = app ] || [ "$package" = trial ]; then . windows/window.sh; fi
    ;;
  *) blood="${BLOOD:-$PWD/../native/beyin/build/blood/bin/blood}" ;;
esac
"$blood" --version | grep -q '^blood 0\.0\.24 ' || { echo "Blood 0.0.24 was not found at $blood" >&2; exit 1; }
cd "$package"
# Without a target Blood would test the whole workspace, its own window packages included.
if [ "$*" = test ]; then set -- test ./*_tests.blood; fi
exec "$blood" "$@"
