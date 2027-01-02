# What the window needs on top of link.sh. Only GCC brings Windows' own headers, so it compiles the C of `pkg/ui`, while
# Clang compiles and links the rest; `cc` sits between Blood and the two. Sourced by blood.sh.
[ "$LINK/gcc.obj" -nt windows/gcc.c ] || gcc -O2 -c windows/gcc.c -o "$LINK/gcc.obj"
"$LLVM/llvm-ar" rs "$LINK/lib/msvcrt.lib" "$LINK/gcc.obj"
[ "$LINK/bin/cc.exe" -nt windows/cc/main.blood ] || (cd windows/cc && "$blood" build -o "$LINK/bin/cc.exe")
# Blood lets a fetched package read only its own files and the headers beside the compiler, so Windows' headers go there.
if [ ! -e "$LINK/include/done" ]; then
    mkdir -p "$LINK/include"
    cp -r "$(dirname "$(command -v gcc)")/../x86_64-w64-mingw32/include" "$LINK/include/windows"
    cp -r "$(dirname "$(gcc -print-libgcc-file-name)")/include" "$LINK/include/gcc"
    touch "$LINK/include/done"
fi
export CC_HEADERS="$(cygpath -m "$LINK/include")"
export CC_CLANG="$BLOOD_CC" CC_GCC="$(cygpath -m "$(command -v gcc)")"
BLOOD_CC="$(cygpath -m "$LINK/bin/cc.exe")"
