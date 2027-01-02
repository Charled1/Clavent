"""Stands in for a program that speaks the Agent Client Protocol: same messages, no model and no network."""
import json
import subprocess
import sys
import time

sys.stdin.reconfigure(encoding="utf-8")
sys.stdout.reconfigure(encoding="utf-8", newline="\n")
how, args = sys.argv[1], sys.argv[2:]
S, model = "oturum-1", "a/1"


def put(**line):
    print(json.dumps({"jsonrpc": "2.0", **line}, ensure_ascii=False), flush=True)


def hear():
    line = sys.stdin.readline()
    return json.loads(line) if line else sys.exit(0)


def tell(name, /, **update):
    put(method="session/update", params={"sessionId": S, "update": {"sessionUpdate": name, **update}})


def said(text):
    tell("agent_message_chunk", content={"type": "text", "text": text})


def done(reason="end_turn"):
    tell("usage_update", used=1, size=2, cost={"amount": 0.25, "currency": "USD"})
    put(id=turn, result={"stopReason": reason, "usage": {"inputTokens": 3, "cachedReadTokens": 7, "outputTokens": 5}})


def failed(code, message):
    put(id=turn, error={"code": code, "message": message})


def ask(number, options, **call):
    put(id=number, method="session/request_permission", params={"sessionId": S, "toolCall": {"toolCallId": "t", **call}, "options": options})
    answer = hear()
    assert answer["id"] == number
    return answer["result"]["outcome"]


if args == ["--version"]:
    print("sahte-acp 0.0.0")
    sys.exit(0)
assert args == ["acp"]

job = turn = None
while job is None:
    m = hear()
    method, p = m["method"], m.get("params", {})
    if method == "initialize":
        assert p["protocolVersion"] == 1
        put(id=m["id"], result={"protocolVersion": 1, "agentCapabilities": {"loadSession": how != "unutkan"}, "authMethods": []})
    elif method in ("session/new", "session/load"):
        assert p["mcpServers"] == []
        if how == "girissiz":
            put(id=m["id"], error={"code": -32000, "message": "Authentication required"})
            continue
        S = p.get("sessionId", S)
        if method == "session/load":
            said("eski söz")
        more = {"configOptions": [{"id": "mode", "category": "mode", "currentValue": "x", "options": [{"value": "x", "name": "X"}]},
                                  {"id": "m", "category": "model", "currentValue": model,
                                   "options": [{"value": "a/1", "name": "A"}, {"value": "haiku", "name": "H"}]}]}
        if how == "eski":
            more = {"models": {"currentModelId": "a/1", "availableModels": [{"modelId": "haiku", "name": "H"}]}}
        put(id=m["id"], result={"sessionId": S, **({} if how == "modelsiz" else more)})
    elif method == "session/set_config_option":
        assert p["configId"] == "m"
        model = p["value"]
        put(id=m["id"], result={"configOptions": []})
    elif method == "session/set_model":
        assert how == "eski"
        put(id=m["id"], result={})
    elif method == "session/prompt":
        assert p["sessionId"] == S
        job, turn = p["prompt"][0]["text"], m["id"]

if how in ("duz", "eski"):
    tell("agent_thought_chunk", content={"type": "text", "text": "düşünce"})
    tell("tool_call", toolCallId="t", title="Oku", kind="read", locations=[{"path": "çalışma/ığüşöç.txt"}])
    said("Yanıt")
    said(": ")
    said(job)
    done()
elif how == "bozuk":
    print('{"method":"ses', flush=True)
    print("düz yazı", flush=True)
    tell("yeni_bir_sey", a=1)
    print("[1,2]", flush=True)
    said("sürdü")
    done()
elif how == "olur":
    said("başladım")
    time.sleep(0.2)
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
    failed(-32603, "You have hit your usage limit")
elif how == "hata":
    failed(-32603, "olmadı")
elif how in ("bekle", "yetim", "inat"):
    child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(120)"])
    said(f"cocuk {child.pid}")
    if how == "yetim":
        time.sleep(1.5)
        sys.exit(3)
    if how == "inat":
        time.sleep(120)
    assert hear()["method"] == "session/cancel"
    done("cancelled")
elif how == "soz":
    said("dinliyorum")
    time.sleep(1)
    done()
    m = hear()
    assert m["method"] == "session/prompt"
    turn = m["id"]
    said("son: " + m["params"]["prompt"][0]["text"])
    done()
elif how == "sorar":
    put(id="tuhaf", method="fs/read_text_file", params={"path": "x"})
    assert hear()["error"]["code"] == -32601
    all_kinds = [{"optionId": "hep", "kind": "allow_always"}, {"optionId": "bir-kez", "kind": "allow_once"}, {"optionId": "olmaz", "kind": "reject_once"}]
    answers = [ask(5, all_kinds, kind="execute", title="komut", rawInput={"command": "git push"}),
               ask("iki", all_kinds, kind="edit", title="yaz", locations=[{"path": "C:/disari/a.txt"}]),
               ask(7, all_kinds[:1], kind="execute", title="komut", rawInput={"command": "shutdown /r"})]
    said(json.dumps(answers))
    done()
sys.stdin.read()
