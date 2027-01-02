"""Stands in for `codex app-server` in the tests: same messages, no model and no network."""
import json
import subprocess
import sys
import time

sys.stdin.reconfigure(encoding="utf-8")
sys.stdout.reconfigure(encoding="utf-8", newline="\n")
how, args = sys.argv[1], sys.argv[2:]
T = "konu-1"


def put(**line):
    print(json.dumps(line, ensure_ascii=False), flush=True)


def hear():
    line = sys.stdin.readline()
    return json.loads(line) if line else sys.exit(0)


def tell(method, **params):
    put(method=method, params={"threadId": T, "turnId": "tur", **params})


def said(text):
    tell("item/completed", item={"type": "agentMessage", "id": "m", "text": text})


def done(status="completed", error=None):
    tell("thread/tokenUsage/updated", tokenUsage={"last": {"inputTokens": 10, "outputTokens": 5}, "total": {}})
    tell("turn/completed", turn={"id": "tur", "status": status, "error": error, "items": []})


if args == ["--version"]:
    print("sahte-codex 0.0.0")
    sys.exit(0)
assert args == ["app-server"]

job, model = None, "varsayilan"
while job is None:
    m = hear()
    method, p = m["method"], m.get("params", {})
    if method == "initialize":
        assert p["clientInfo"]["name"] == "clavent"
        put(id=m["id"], result={})
    elif method == "account/read":
        account = None if how == "girissiz" else {"type": "chatgpt", "email": "gizli@ornek.com", "planType": "plus"}
        put(id=m["id"], result={"account": account, "requiresOpenaiAuth": True})
    elif method == "model/list":
        first = "cursor" not in p
        put(id=m["id"], result={"data": [{"model": "a" if first else "b", "displayName": "A" if first else "B", "hidden": False},
                                         {"model": "x", "displayName": "X", "hidden": True}], "nextCursor": "2" if first else None})
    elif method in ("thread/start", "thread/resume"):
        assert p["approvalPolicy"] == "on-request" and p["approvalsReviewer"] == "user" and p["sandbox"] == "workspace-write"
        T = p.get("threadId", T)
        put(id=m["id"], result={"thread": {"id": T}, "model": p.get("model", model)})
    elif method == "turn/start":
        job = p["input"][0]["text"]
        put(id=m["id"], result={"turn": {"id": "tur"}})
        tell("turn/started", turn={"id": "tur"})

if how == "duz":
    tell("item/agentMessage/delta", delta="Yanıt", itemId="m")
    tell("item/started", item={"type": "commandExecution", "id": "c", "command": "çalışma/ığüşöç.txt"})
    put(method="item/completed", params={"threadId": "baska", "item": {"type": "agentMessage", "text": "yardımcının sözü"}})
    put(method="turn/completed", params={"threadId": "baska", "turn": {"status": "completed"}})
    said("Yanıt: " + job)
    done()
elif how == "bozuk":
    print('{"method":"ite', flush=True)
    print("düz yazı", flush=True)
    put(method="yeni/birSey", params={"a": 1})
    print("[1,2]", flush=True)
    said("sürdü")
    done()
elif how == "olur":
    said("başladım")
    print("disk doldu", file=sys.stderr, flush=True)
    sys.exit(7)
elif how == "uzun":
    said("ş" * 1_000_000)
    done()
elif how == "gurultu":
    sys.stderr.write("x" * 2_000_000)
    sys.stderr.flush()
    done()
elif how == "sinir":
    done("failed", {"message": "limit", "codexErrorInfo": "usageLimitExceeded"})
elif how == "hata":
    done("failed", {"message": "olmadı", "codexErrorInfo": {"httpConnectionFailed": {}}})
elif how in ("bekle", "yetim", "inat"):
    child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(120)"])
    said(f"cocuk {child.pid}")
    if how == "yetim":
        time.sleep(1.5)
        sys.exit(3)
    if how == "inat":
        time.sleep(120)
    m = hear()
    assert m["method"] == "turn/interrupt" and m["params"] == {"threadId": T, "turnId": "tur"}
    put(id=m["id"], result={})
    done("interrupted")
elif how == "soz":
    said("dinliyorum")
    m = hear()
    assert m["method"] == "turn/steer" and m["params"]["expectedTurnId"] == "tur"
    put(id=m["id"], result={"turnId": "tur"})
    said("son: " + m["params"]["input"][0]["text"])
    done()
elif how == "sorar":
    put(id="tuhaf", method="item/tool/call", params={"tool": "x"})
    assert hear()["error"]["code"] == -32601
    tell("item/started", item={"type": "fileChange", "id": "d", "changes": [{"path": "a.txt", "diff": "+yeni", "kind": {"type": "add"}}]})
    put(id=71, method="item/commandExecution/requestApproval", params={"threadId": T, "itemId": "c", "command": "git push", "cwd": "C:/is"})
    first = hear()
    put(id="72", method="item/fileChange/requestApproval", params={"threadId": T, "itemId": "d", "reason": "klasör dışı"})
    second = hear()
    put(id=73, method="item/permissions/requestApproval", params={"threadId": T, "itemId": "e", "permissions": {"network": {"enabled": True}}})
    third = hear()
    said(json.dumps([[x["id"], x["result"]] for x in (first, second, third)]))
    done()
elif how == "bekler":
    put(id=5, method="item/commandExecution/requestApproval", params={"threadId": T, "itemId": "c", "command": "git push", "cwd": "C:/is"})
    said(json.dumps(hear()["result"]))
    done()
sys.stdin.read()
