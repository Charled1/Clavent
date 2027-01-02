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
            # (2026-12-26). A new try gets another server and goes on where the last one stopped: starting over each time
            # never reached the end on a slow evening (2027-01-02).
            to=$dir/$name.$part.part
            rm -f "$to"
            for try in $(seq 1 30); do
                curl -fsSL --connect-timeout 20 --speed-limit 400000 --speed-time 20 --max-time 120 -C - -o "$to" "$url.$part" && break
                [ "$try" -lt 30 ] || exit 1
                echo "try $try of $name.$part stopped at $(stat -c %s "$to" 2>/dev/null || echo 0) bytes" >&2
                sleep 2
            done
        done
        echo "$(cut -c1-128 "$dir/$name.$ext.sha512.part")  $dir/$name.$ext.part" | sha512sum -c --quiet
        mv "$dir/$name.$ext.sha512.part" "$dir/$name.$ext.sha512"
        mv "$dir/$name.$ext.part" "$dir/$name.$ext"
    done
done
