"""A pretend model at home for the phone test. It has no key and no certificate."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# It writes its tool call as text, like small models do.
FIRST = 'Let me look.\n```json\n{"tool": "list_notebooks", "arguments": {}}\n```'


class Model(BaseHTTPRequestHandler):
    def answer(self, kind, text):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.end_headers()
        self.wfile.write(text.encode())

    def do_GET(self):
        self.answer("application/json", json.dumps({"object": "list", "data": [{"id": "home-model_iq2", "object": "model"}]}))

    def do_POST(self):
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        looked = any("home.org" in str(m["content"]) for m in request["messages"] if m["role"] != "system")
        text = "You have one notebook." if looked else FIRST
        self.answer("text/event-stream", "data: " + json.dumps({"choices": [{"delta": {"content": text}}]}) + "\n\ndata: [DONE]\n\n")


ThreadingHTTPServer(("", 8099), Model).serve_forever()
