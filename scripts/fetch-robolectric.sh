#!/usr/bin/env bash
# Puts the Android jars Robolectric needs into ~/.m2 before the tests: it downloads them itself without a second try, and
# one failed download took 137 tests down (2026-12-25). Versions belong to robolectric in gradle/libs.versions.toml.
set -euo pipefail
for v in "$@"; do
    dir=~/.m2/repository/org/robolectric/android-all-instrumented/$v
    name=android-all-instrumented-$v
    url=https://repo1.maven.org/maven2/org/robolectric/android-all-instrumented/$v/$name
    mkdir -p "$dir"
    for ext in pom jar; do
        [ -s "$dir/$name.$ext" ] && continue
        for part in "$ext.sha512" "$ext"; do
            # A connection that goes quiet or drips is a failed one: it held the job for an hour, and at 10 KB/s for 28 minutes
            # (2026-12-26). A new try gets another server.
            curl -fsSL --connect-timeout 20 --speed-limit 400000 --speed-time 20 --max-time 300 --retry 6 --retry-all-errors --retry-delay 5 \
                -o "$dir/$name.$part.part" "$url.$part"
        done
        echo "$(cut -c1-128 "$dir/$name.$ext.sha512.part")  $dir/$name.$ext.part" | sha512sum -c --quiet
        mv "$dir/$name.$ext.sha512.part" "$dir/$name.$ext.sha512"
        mv "$dir/$name.$ext.part" "$dir/$name.$ext"
    done
done
