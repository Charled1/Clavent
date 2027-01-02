#!/usr/bin/env bash
# GitHub'ın tek kullanımlık makinesinde yer açar: bu derlemenin hiç kullanmadığı hazır paketler gider.
[ "${GITHUB_ACTIONS:-}" = true ] || exit 0
sudo rm -rf /usr/share/dotnet /usr/local/.ghcup /opt/ghc /usr/share/swift /opt/hostedtoolcache/CodeQL
df -h / | tail -1
