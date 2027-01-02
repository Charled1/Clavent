"""Exit code 0 when no process has this id, 1 when one runs."""
import os
import subprocess
import sys

pid = sys.argv[1]
if os.name == "nt":
    sys.exit(f'"{pid}"' in subprocess.run(["tasklist", "/fi", f"PID eq {pid}", "/fo", "csv", "/nh"], capture_output=True, text=True, errors="replace").stdout)
try:
    os.kill(int(pid), 0)
except ProcessLookupError:
    sys.exit(0)
sys.exit(1)
