"""Stands in for Claude Code in the tests: same arguments, same lines, no model and no network."""
import json
import os
import subprocess
import sys
import time

sys.stdin.reconfigure(encoding="utf-8")
sys.stdout.reconfigure(encoding="utf-8", newline="\n")
how, args = sys.argv[1], sys.argv[2:]


def put(**line):
    print(json.dumps(line, ensure_ascii=False), flush=True)


def heard():
    line = sys.stdin.readline()
    return json.loads(line)["message"]["content"][0]["text"] if line else None


def after(name):
    return args[args.index(name) + 1] if name in args else None


def said(text, **more):
    put(type="assistant", message={"content": [{"type": "text", "text": text}]}, parent_tool_use_id=None, **more)


def done(text, subtype="success", error=False):
    put(type="result", subtype=subtype, is_error=error, result=text, total_cost_usd=0.25,
        usage={"input_tokens": 3, "cache_read_input_tokens": 7, "output_tokens": 5})


if args == ["--version"]:
    print("0.0.0 (sahte)")
    sys.exit(0)
if args == ["auth", "status"]:
    print(json.dumps({"loggedIn": how != "girissiz", "authMethod": "none" if how == "girissiz" else "claude.ai"}))
    sys.exit(1 if how == "girissiz" else 0)

assert after("--permission-prompt-tool") == "stdio"


def ask(number, tool, **given):
    put(type="control_request", request_id=f"s{number}", request={"subtype": "can_use_tool", "tool_name": tool, "input": given, "tool_use_id": "t"})
    answer = json.loads(sys.stdin.readline())["response"]
    assert answer["subtype"] == "success" and answer["request_id"] == f"s{number}"
    return answer["response"]


assert "--bare" not in args and "bypassPermissions" not in args
job = heard()
put(type="system", subtype="init", session_id=after("--resume") or "yeni", model=after("--model") or "varsayilan",
    apiKeySource="ANTHROPIC_API_KEY" if how == "anahtar" else "none", cwd=os.getcwd())

if how == "duz":
    put(type="stream_event", parent_tool_use_id=None, event={"type": "content_block_delta", "delta": {"type": "text_delta", "text": "Yanıt"}})
    put(type="assistant", parent_tool_use_id=None,
        message={"content": [{"type": "tool_use", "id": "t", "name": "Read", "input": {"file_path": "çalışma/ığüşöç.txt"}}]})
    put(type="assistant", parent_tool_use_id="t", message={"content": [{"type": "text", "text": "yardımcının sözü"}]})
    said("Yanıt: " + job)
    done("Yanıt: " + job)
elif how == "bozuk":
    print('{"type":"assis', flush=True)
    print("düz yazı", flush=True)
    put(type="yeni_bir_sey", a=1)
    print("[1,2]", flush=True)
    said("sürdü")
    done("sürdü")
elif how == "olur":
    said("başladım")
    print("disk doldu", file=sys.stderr, flush=True)
    sys.exit(7)
elif how == "uzun":
    said("ş" * 1_000_000)
    done("tamam")
elif how == "gurultu":
    sys.stderr.write("x" * 2_000_000)
    sys.stderr.flush()
    done("tamam")
elif how == "sinir":
    put(type="rate_limit_event", rate_limit_info={"status": "rejected"})
    done("limit", error=True)
elif how == "hata":
    done(None, subtype="error_during_execution", error=True)
elif how in ("bekle", "yetim"):
    child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(120)"])
    said(f"cocuk {child.pid}")
    if how == "yetim":
        time.sleep(1.5)
        sys.exit(3)
    time.sleep(120)
elif how == "anahtar":
    time.sleep(120)
elif how == "soz":
    said("dinliyorum")
    more = heard()
    done("ilk")
    put(type="system", subtype="init", session_id="x", model="varsayilan", apiKeySource="none")
    while more:
        done("son: " + more)
        more = heard()
elif how == "sorar":
    put(type="control_request", request_id="h", request={"subtype": "hook_callback"})
    assert json.loads(sys.stdin.readline())["response"]["subtype"] == "error"
    answers = [ask(1, "Bash", command="git push"), ask(2, "Write", file_path="C:/disari/a.txt", content="yeni"), ask(3, "Bash", command="shutdown /r")]
    done(json.dumps(answers, ensure_ascii=False))
elif how == "bekler":
    done(json.dumps(ask(1, "Bash", command="git push"), ensure_ascii=False))
