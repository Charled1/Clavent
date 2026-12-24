#!/system/bin/sh
# Host-side bridge: runs a script inside the app's proot Ubuntu, from adb.
#
# Usage (app must be a debuggable build, so run-as works):
#   adb push adb-proot.sh /data/local/tmp/
#   adb shell run-as dev.clavent sh /data/local/tmp/adb-proot.sh /spike/<script>
#
# The first argument is the script to run inside the guest (under /data/local/tmp, bound at /spike).
# PHONE_MCP_TOKEN is exported into the guest so {env:PHONE_MCP_TOKEN} headers work.
#
# The library path changes on every reinstall; the PC passes it in LIBDIR (from dumpsys),
# because the app uid cannot list /data/app to find it itself.
PKG="${PKG:-dev.clavent}"
DATA=/data/user/0/$PKG
LIB=${LIBDIR:-$(ls -d /data/app/*/$PKG-*/lib/arm64 2>/dev/null | head -1)}
if [ -z "$LIB" ]; then echo "no native lib dir found (pass LIBDIR from dumpsys)"; exit 1; fi
TOKEN=$(sed -n 's/.*<string name="token">\([^<]*\)<\/string>.*/\1/p' $DATA/shared_prefs/phone_mcp.xml 2>/dev/null)

export PROOT_LOADER=$LIB/libproot-loader.so
export PROOT_LOADER_32=$LIB/libproot-loader32.so
export PROOT_TMP_DIR=$DATA/files/tmp
export LD_LIBRARY_PATH=$LIB

exec $LIB/libproot.so --kill-on-exit --link2symlink -0 -r $DATA/files/rootfs \
  -b /dev -b /proc -b /sys -b /proc/self/fd:/dev/fd -b $DATA/files/tmp:/dev/shm -b /data/local/tmp:/spike -w /root \
  /usr/bin/env -i \
  HOME=/root USER=root LANG=C.UTF-8 TERM=xterm-256color TMPDIR=/tmp \
  PHONE_MCP_TOKEN=$TOKEN \
  PATH=/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
  /bin/bash ${1:-/bin/bash -i}
