"""Stands in for a tool server (MCP): two tools, over its input and output, or at an address with `--port`."""
import json
import os
import sys

TOOLS = [{"name": "topla", "description": "Adds two numbers.", "inputSchema": {"type": "object", "properties": {"a": {"type": "integer"}, "b": {"type": "integer"}}, "required": ["a", "b"]}},
         {"name": "sil", "description": "Deletes a record.", "inputSchema": {"type": "object", "properties": {}}}]


def answer(m, key):
    """What to say to one message, or None."""
    if "id" not in m:
        return None
    if m["method"] == "initialize":
        result = {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}}, "serverInfo": {"name": "sahte", "version": "1"}}
    elif m["method"] == "tools/list":
        result = {"tools": TOOLS}
    elif m["method"] == "tools/call":
        p = m["params"]
        args = p.get("arguments", {})
        said = str(args["a"] + args["b"]) if p["name"] == "topla" else "silindi"
        result = {"content": [{"type": "text", "text": f"{said}{' anahtarla' if key == 'gizli-anahtar-1' else ''}"}], "isError": False}
    else:
        return {"jsonrpc": "2.0", "id": m["id"], "error": {"code": -32601, "message": "not supported"}}
    return {"jsonrpc": "2.0", "id": m["id"], "result": result}


def near():
    sys.stdin.reconfigure(encoding="utf-8")
    sys.stdout.reconfigure(encoding="utf-8", newline="\n")
    for line in sys.stdin:
        said = answer(json.loads(line), os.environ.get("SAHTE_ANAHTAR", ""))
        if said:
            print(json.dumps(said, ensure_ascii=False), flush=True)


def far(port):
    from http.server import BaseHTTPRequestHandler, HTTPServer

    class H(BaseHTTPRequestHandler):
        def do_POST(self):
            m = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            key = self.headers.get("Authorization", "").removeprefix("Bearer ")
            if key != "gizli-anahtar-1":
                self.send_response(401)
                self.end_headers()
                return
            if m["method"] != "initialize" and self.headers.get("Mcp-Session-Id") != "oturum-7":
                self.send_response(400)
                self.end_headers()
                return
            said = answer(m, key)
            self.send_response(200 if said else 202)
            # One message as plain JSON, the others as a stream of events.
            stream = m["method"] != "initialize"
            self.send_header("Content-Type", "text/event-stream" if stream else "application/json")
            if not stream:
                self.send_header("Mcp-Session-Id", "oturum-7")
            self.end_headers()
            if said:
                line = json.dumps(said, ensure_ascii=False)
                self.wfile.write((f"event: message\ndata: {line}\n\n" if stream else line).encode())

        def log_message(self, *_):
            pass

    server = HTTPServer(("127.0.0.1", port), H)
    print(server.server_port, flush=True)
    server.serve_forever()


if len(sys.argv) > 2 and sys.argv[1] == "--port":
    far(int(sys.argv[2]))
else:
    near()
