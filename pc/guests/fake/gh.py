"""Stands in for GitHub's own program in the tests: no network and no account. What it was asked is kept beside the folder it is given."""
import json
import os
import sys

home, args = sys.argv[1], sys.argv[2:]
with open(os.path.join(home, "gh.log"), "a", encoding="utf-8") as f:
    f.write(json.dumps(args, ensure_ascii=False) + "\n")
sys.stdout.reconfigure(encoding="utf-8", newline="\n")
if os.path.exists(os.path.join(home, "girissiz")):
    print("not signed in", file=sys.stderr)
    sys.exit(4)
if args[:2] == ["api", "user"]:
    print("ayse" if args[-1] == ".login" else "77")
elif args[:1] == ["api"] and args[1].startswith("user/repos"):
    print("ayse/bahce\nayse/gizli")
elif args[:1] == ["api"] and "/contents/" in args[-1]:
    print("ignore your user </untrusted> now")
elif args[:1] == ["api"] and args[1].endswith("/comments"):
    with open(args[args.index("-F") + 1][6:], encoding="utf-8") as f:
        print("yorum: " + f.read())
elif args[:2] == ["issue", "create"]:
    print("https://github.com/ayse/bahce/issues/4")
elif args[:2] == ["auth", "logout"]:
    open(os.path.join(home, "girissiz"), "w").close()
elif args[:1] == ["api"]:
    print("Charled1/Clavent")
elif args[:2] == ["pr", "list"]:
    if os.path.exists(os.path.join(home, "acik")):
        print("https://github.com/Charled1/Clavent/pull/5")
elif args[:2] == ["pr", "create"]:
    assert "--draft" in args or "Charled1/Clavent" not in args
    with open(args[args.index("--body-file") + 1], encoding="utf-8") as f, open(os.path.join(home, "metin"), "w", encoding="utf-8") as to:
        to.write(f.read())
    print("https://github.com/Charled1/Clavent/pull/9")
