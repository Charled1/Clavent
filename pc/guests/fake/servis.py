"""Stands in for a model service with the usual address layout: GET /v1/models and POST /v1/chat/completions. No network, no model.
It wants the key it is started with. To ten small jobs it knows the answers; "yaz" makes it call the program's write tool once."""
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

port, key, log = int(sys.argv[1]), sys.argv[2], sys.argv[3]


def answer(said):
    m = re.search(r"(\d+)\s*([+*-])\s*(\d+)", said)
    if m:
        a, b = int(m[1]), int(m[3])
        return str({"+": a + b, "*": a * b, "-": a - b}[m[2]])
    return "tamam"


class H(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def allowed(self):
        if key == "-" or self.headers.get("Authorization") == "Bearer " + key:
            return True
        self.reply(401, {"error": {"message": "bad key " + str(self.headers.get("Authorization"))}})
        return False

    def reply(self, code, what):
        body = json.dumps(what).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.allowed():
            self.reply(200, {"object": "list", "data": [{"id": "minik-1"}, {"id": "kocaman-2"}]})

    def do_POST(self):
        want = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if not self.allowed():
            return
        said = [m for m in want["messages"] if m["role"] == "user"][-1]["content"]
        if not isinstance(said, str):
            said = " ".join(p.get("text", "") for p in said)
        with open(log, "a", encoding="utf-8") as f:
            f.write(json.dumps({"model": want["model"], "said": said[-200:], "last": want["messages"][-1]["role"], "tools": [t["function"]["name"] for t in want.get("tools", [])]}, ensure_ascii=False) + "\n")
        tools = {t["function"]["name"]: t["function"] for t in want.get("tools", [])}
        delta = {"role": "assistant", "content": answer(said)}
        why = "stop"
        if "yaz:" in said and "write" in tools and want["messages"][-1]["role"] == "user":
            names = list(tools["write"]["parameters"]["properties"])
            path = next(n for n in names if "path" in n.lower())
            delta = {"role": "assistant", "tool_calls": [{"index": 0, "id": "c1", "type": "function", "function": {"name": "write", "arguments": json.dumps({path: said.split("yaz:")[1].split()[0], "content": "merhaba\n"})}}]}
            why = "tool_calls"
        base = {"id": "x", "object": "chat.completion.chunk", "created": 1, "model": want["model"]}
        if not want.get("stream"):
            self.reply(200, {"id": "x", "object": "chat.completion", "created": 1, "model": want["model"], "choices": [{"index": 0, "message": delta, "finish_reason": why}], "usage": {"prompt_tokens": 9, "completion_tokens": 1, "total_tokens": 10}})
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for piece in ({**base, "choices": [{"index": 0, "delta": delta, "finish_reason": None}]}, {**base, "choices": [{"index": 0, "delta": {}, "finish_reason": why}], "usage": {"prompt_tokens": 9, "completion_tokens": 1, "total_tokens": 10}}):
            self.wfile.write(("data: " + json.dumps(piece) + "\n\n").encode())
        self.wfile.write(b"data: [DONE]\n\n")


ThreadingHTTPServer(("127.0.0.1", port), H).serve_forever()
