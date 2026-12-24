#!/bin/bash
# What did bash pass as the message argument? (quote hunt, 2026-11-19)
printf 'ARGCOUNT:%d\n' "$#"
i=1
for a in "$@"; do
  printf 'ARG%d:[%s]\n' "$i" "$a"
  i=$((i + 1))
done
