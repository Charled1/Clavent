# SPDX-License-Identifier: MPL-2.0
# From Charled1/blood-port. Lets Blood link Windows programs without Visual Studio: Clang and LLD come from the Android NDK, the
# import libraries from MinGW-w64 (WinLibs, UCRT). Sourced by the other scripts, after env.sh.
[ -d "$NDK" ] || lack "the Android NDK in $NDK" "Install it with: sdkmanager \"ndk;$NDK_VERSION\", or set ANDROID_HOME. Windows builds use its Clang."
command -v gcc > /dev/null || lack "gcc" "Install MinGW-w64 with UCRT and add its bin folder to PATH, for example: winget install BrechtSanders.WinLibs.POSIX.UCRT"
LLVM="$(ls -d "$NDK"/toolchains/llvm/prebuilt/windows-x86_64/bin)"
: "${MINGW_LIB:=$(gcc -print-file-name=libkernel32.a | xargs dirname)}"
LINK=$(cygpath -u "${PORT_LINK:-$PWD/build/link}")
mkdir -p "$LINK/bin" "$LINK/lib"
[ -e "$LINK/bin/lld-link.exe" ] || { cp "$LLVM"/clang.exe "$LLVM"/*.dll "$LINK/bin/"; cp "$LLVM/ld.lld.exe" "$LINK/bin/lld-link.exe"; }
for pair in kernel32 ucrt vcruntime:vcruntime140 bcrypt ws2_32 synchronization; do
    cp "$MINGW_LIB/lib${pair#*:}.a" "$LINK/lib/${pair%%:*}.lib"
done
for lib in d3d12 dxgi dwrite dcomp dwmapi imm32 ole32 oleaut32 dxguid user32 gdi32 shell32 advapi32 uuid; do
    [ -e "$LINK/lib/$lib.lib" ] || cp "$MINGW_LIB/lib$lib.a" "$LINK/lib/$lib.lib"
done
CC="$LINK/bin/clang.exe --target=x86_64-pc-windows-msvc -O2 -ffreestanding -c"
$CC windows/crt.c -o "$LINK/crt.obj"
$CC windows/exe.c -o "$LINK/exe.obj"
rm -f "$LINK"/lib/{msvcrt,oldnames,legacy_stdio_definitions}.lib
"$LLVM/llvm-ar" rcs "$LINK/lib/msvcrt.lib" "$LINK/crt.obj" "$LINK/exe.obj"
# Older MinGW-w64 releases lack these, so take them from Windows itself. The libraries are named
# after two that Blood always asks for and that would otherwise be empty.
import_from() { # library, DLL, functions
    printf 'LIBRARY %s\nEXPORTS\n%s\n' "$2" "$3" > "$LINK/$1.def"
    "$LLVM/llvm-dlltool" -m i386:x86-64 -d "$LINK/$1.def" -l "$LINK/lib/$1.lib"
}
import_from oldnames api-ms-win-crt-runtime-l1-1-0.dll $'_exit\nexit'
import_from legacy_stdio_definitions api-ms-win-crt-private-l1-1-0.dll "_setjmp == __intrinsic_setjmp"
export LIB="$(cygpath -w "$LINK/lib")" BLOOD_CC="$(cygpath -m "$LINK/bin/clang.exe")"
