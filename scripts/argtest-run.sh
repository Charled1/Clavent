#!/bin/bash
# Replicates ChatSession.sendOpenCodeTurn's exact inner command shape — pid echo, exec, single-quoted
# message — with argshow.sh in place of the opencode binary. What arrives at ARG1 is what the engine got.
echo $$ > /root/.claude-phone/argtest.pid
exec /bin/bash /spike/argshow.sh 'Oyunu oyna'
