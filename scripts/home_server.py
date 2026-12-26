"""A stand-in for the user's server in the phone test. It has no certificate, like a server on a private network."""
import base64
import hashlib
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

# The server's real sign-in page, with made-up questions.
PAGE = Path(__file__).parent.parent / "rust/server/page"
SIGN_IN = "/sign-in/secret/"
FILES = {"": ("text.html", "text/html"), "text.js": ("text.js", "text/javascript"), "page.css": ("page.css", "text/css")}

state = {"at": 1, "chat": {"id": "c1", "messages": []}, "mail": [{"name": "Proton", "address": "me@proton.example", "can_sign_in": True}]}


class Server(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def send(self, status, kind, body):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def socket(self):
        key = self.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        self.send_response(101)
        self.send_header("Upgrade", "websocket")
        self.send_header("Connection", "Upgrade")
        self.send_header("Sec-WebSocket-Accept", base64.b64encode(hashlib.sha1(key.encode()).digest()).decode())
        self.end_headers()
        self.wfile.write(b"\x82\x04>>> ")
        self.rfile.read(1)
        self.close_connection = True

    def answer(self):
        if self.path == SIGN_IN + "socket":
            return self.socket()
        if self.path.startswith(SIGN_IN):
            name, kind = FILES[self.path.removeprefix(SIGN_IN)]
            return self.send(200, kind, (PAGE / name).read_bytes())
        size = int(self.headers.get("Content-Length") or 0)
        body = json.loads(self.rfile.read(size)) if size else {}
        signed_in = self.headers["Authorization"] == "Bearer a token"
        if signed_in and body.get("do") == "say":
            words = [("USER", body["text"]), ("ASSISTANT", "You have one notebook.")]
            state["chat"]["messages"] = [{"role": role, "text": text} for role, text in words]
            state["at"] += 1
        good = {"path": SIGN_IN} if self.path == "/v1/sign-in/Proton" else state
        self.send(200 if signed_in else 401, "application/json", json.dumps(good if signed_in else {"problem": "wrong token"}).encode())

    do_GET = do_POST = do_PUT = answer


ThreadingHTTPServer(("", 8099), Server).serve_forever()
