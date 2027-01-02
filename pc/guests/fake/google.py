# Stands in for Google's voice and music, and for its price page. Arguments: port, key, log file.
import base64, http.server, io, json, sys, wave

PORT, KEY, LOG = int(sys.argv[1]), sys.argv[2], sys.argv[3]
PAGE = """## Gemini 3.8 Flash TTS {#gemini-3.8-flash-tts}

*[`gemini-3.8-flash-tts`](/docs/models/gemini-3.8-flash-tts)*

Standard

Equivalent to $0.00225 per 10s audio through December 31, 2026.
Equivalent to $0.0045 per 10s audio starting January 1, 2027.

Batch

Equivalent to $0.9 per 10s audio

## Lyria 3.5 {#lyria-3-5}

*[`lyria-3.5`](/docs/models/lyria-3.5)*

$0.08 per song

## Lyria 4 {#lyria-4}

$0.10 per song*
"""


def sound(seconds):
    out = io.BytesIO()
    with wave.open(out, "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(24000)
        w.writeframes(b"\x00\x01" * (24000 * seconds))
    return out.getvalue()


class Google(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send(self, code, body):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.send(200, PAGE.encode())

    def do_POST(self):
        asked = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.headers.get("x-goog-api-key") != KEY:
            return self.send(403, b'{"error":"' + str(self.headers.get("x-goog-api-key")).encode() + b'"}')
        said = asked["input"] if isinstance(asked["input"], str) else asked["input"][0]["content"][0]["text"]
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(asked["model"] + "|" + said.replace("\n", " ") + "\n")
        part = {"type": "audio", "data": base64.b64encode(sound(2)).decode()}
        if "yasak" in said:
            part = {"type": "text", "text": "no"}
        self.send(200, json.dumps({"steps": [{"type": "model_output", "content": [{"type": "text", "text": "x"}, part]}]}).encode())


http.server.HTTPServer(("127.0.0.1", PORT), Google).serve_forever()
