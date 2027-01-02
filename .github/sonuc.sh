#!/usr/bin/env bash
# cikti/ içindekileri tek commit olarak "sonuc" (ya da DAL) dalına koyar; her yazış eskisinin yerine geçer.
set -euo pipefail
dal=${DAL:-sonuc}
d=$(mktemp -d); cd "$d"
git init -q -b "$dal"
find "$GITHUB_WORKSPACE/cikti" -maxdepth 1 -type f -size -95M -exec cp {} . \;
# Uygulama dosyası tek parça sığmaz: birleştirmek için cat app-release.apk.* > app.apk
for a in "$GITHUB_WORKSPACE"/cikti/*.apk; do [ -f "$a" ] && split -b 90M -d "$a" "$(basename "$a")." && sha256sum "$a" | cut -c1-64 > apk.sha256; done
[ -d "$GITHUB_WORKSPACE/cikti/resim" ] && cp -r "$GITHUB_WORKSPACE/cikti/resim" . || true
ls -l "$GITHUB_WORKSPACE/cikti" > liste.txt
echo "$GITHUB_SHA" > commit.txt
git add -A
git -c user.name=derle -c user.email=derle@users.noreply.github.com commit -qm "Sonuç: $GITHUB_SHA"
git -c http.extraheader="AUTHORIZATION: basic $(printf 'x-access-token:%s' "$GH_TOKEN" | base64 -w0)" push -qf "https://github.com/$GITHUB_REPOSITORY" "$dal"
