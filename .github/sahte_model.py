#!/usr/bin/env python3
"""Öykünücü denemesinin sahte model servisi: OpenAI biçiminde akıtır, senaryoyu son kullanıcı sözünden seçer.
Gerçek hesap, anahtar ya da ağ kullanmaz. Gelen istekleri istekler.txt içine özetler."""
import base64, json, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOG = open(sys.argv[1], "a", buffering=1)


def text(m):
    c = m.get("content")
    return c if isinstance(c, str) else " ".join(p.get("text", "") for p in c or [] if isinstance(p, dict))


def plan(body):
    """(söz, araç çağrıları)"""
    ms = body["messages"]
    system = " ".join(text(m) for m in ms if m["role"] in ("system", "developer"))
    last = max(i for i, m in enumerate(ms) if m["role"] == "user")
    asked, did = text(ms[last]), [m for m in ms[last:] if m["role"] == "tool"]
    # Bilerek döngü: aynı aracı aynı girdiyle hep yeniden ister, yalnız Durdur keser.
    if "tekrar" in asked or ("of the crew" in system and "dongu" in asked):
        time.sleep(.3)
        return "", [("web_fetch", {"url": "https://ornek.invalid"}) if "of the crew" in system else ("budget_status", {})]
    if "dongu" in asked and not did:
        return "Ekip dönüyor.", [("helper_run", {"agent": a, "work": "dongu"}) for a in IDS[:1]]
    if "of the crew" in system:
        time.sleep(12)
        return "Rapor: örnek kayıtlara baktım, eksik yok.", []
    if did:
        return "Bitti. " + " | ".join(text(m).strip().splitlines()[0][:80] for m in did if text(m).strip()), []
    if "yogun" in asked:
        return "Yoğunluğa rağmen buradayım.", []
    if "butce" in asked:
        return "", [("area_card", {"area": "budget"})]
    if "terminal" in asked:
        return "", [("bash", {"command": "echo clavent-terminal-calisti"})]
    if "ekip" in asked:
        return "Ekibi çağırıyorum.", [("helper_run", {"agent": a, "work": "Örnek kayıtlara bak ve kısa rapor ver"}) for a in IDS]
    return "Merhaba, buradayım. Bugün ne yapalım?", []


IDS = sys.argv[2].split(",")


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def send(self, kind, data):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        self.send("application/json", json.dumps({"object": "list", "data": [{"id": m, "object": "model"} for m in ("gemini-3.8-flash", "gemini-3.6-flash")]}).encode())

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)))
        tools = [t.get("function", t).get("name") for t in body.get("tools", [])]
        # Yoğun model: ilk model "yogun" sözüne hep 503 der, kardeşi cevap verir.
        if "yogun" in text([m for m in body["messages"] if m["role"] == "user"][-1]) and body["model"] == "gemini-3.8-flash":
            LOG.write(json.dumps({"yol": self.path, "model": body["model"], "yogun": True}) + "\n")
            data = json.dumps([{"error": {"code": 503, "message": "This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.", "status": "UNAVAILABLE"}}]).encode()
            self.send_response(503)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        say, calls = plan(body)
        users = [m for m in body["messages"] if m["role"] == "user"]
        if any(isinstance(m.get("content"), list) or "[File " in text(m) for m in users):
            # Resimler gerçekten JPEG mi, her mesajda kaç tane var, dosyaların yazısı geldi mi.
            seen = [{"resim": sum(base64.b64decode(p["image_url"]["url"].split(",")[1])[:2] == b"\xff\xd8" for p in m["content"] if p.get("type") == "image_url") if isinstance(m["content"], list) else 0, "yazi": text(m)[:600]} for m in users[-6:]]
            LOG.write(json.dumps({"dosyalar": seen, "boy": int(self.headers.get("Content-Length") or 0)}, ensure_ascii=False) + "\n")
            say = "Dosyaları gördüm, son mesajda %d resim var." % seen[-1]["resim"]
        LOG.write(json.dumps({"yol": self.path, "model": body["model"], "ajan": self.headers.get("User-Agent"), "mesaj": len(body["messages"]), "arac": len(tools), "bash": "bash" in tools, "helper": "helper_run" in tools, "son": text(body["messages"][-1])[:200], "cagri": [c[0] for c in calls]}, ensure_ascii=False) + "\n")
        calls = [{"index": i, "id": f"c{time.time_ns()}{i}", "type": "function", "function": {"name": n, "arguments": json.dumps(a, ensure_ascii=False)}} for i, (n, a) in enumerate(calls)]
        why = "tool_calls" if calls else "stop"
        if not body.get("stream"):
            m = {"role": "assistant", "content": say} | ({"tool_calls": calls} if calls else {})
            return self.send("application/json", json.dumps({"id": "x", "object": "chat.completion", "model": "deneme-1", "choices": [{"index": 0, "message": m, "finish_reason": why}], "usage": {"prompt_tokens": 100, "completion_tokens": 20, "total_tokens": 120}}).encode())
        parts = [{"role": "assistant"}] + [{"content": w + " "} for w in say.split()] + ([{"tool_calls": calls}] if calls else [])
        out = [{"id": "x", "object": "chat.completion.chunk", "model": "deneme-1", "choices": [{"index": 0, "delta": d, "finish_reason": None}]} for d in parts]
        out.append({"id": "x", "object": "chat.completion.chunk", "model": "deneme-1", "choices": [{"index": 0, "delta": {}, "finish_reason": why}], "usage": {"prompt_tokens": 100, "completion_tokens": 20, "total_tokens": 120}})
        self.send("text/event-stream", ("".join(f"data: {json.dumps(o, ensure_ascii=False)}\n\n" for o in out) + "data: [DONE]\n\n").encode())


ThreadingHTTPServer(("127.0.0.1", 8099), H).serve_forever()
