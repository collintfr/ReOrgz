"""A stand-in for the user's server in the phone test. It has no certificate, like a server on a private network."""
import base64
import hashlib
import json
import os
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

# The server's real sign-in page, with the questions of Proton Mail Bridge.
PAGE = Path(__file__).parent.parent / "rust/server/page"
SIGN_IN = "/sign-in/secret/"
FILES = {"": ("text.html", "text/html"), "text.js": ("text.js", "text/javascript"), "page.css": ("page.css", "text/css")}

state = {"at": 1, "chat": {"id": "c1", "messages": []}, "mail": [], "programs": [{"program": "proton", "is_ready": True, "download": {"is": "unknown"}}]}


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
        self.close_connection = True
        # These are the bytes of the real program, with its log between them.
        log = '\x1b[33mWARN\x1b[0m[Dec 26 05:12:46.595] Get "https://mail-api.proton.me/tests/ping": no answer\r\n'
        self.tell(log + self.draw(">>> "))
        while self.hear() == "login":
            self.tell("".join(self.draw(">>> " + "login"[:i]) for i in range(1, 6)) + "\r\n")
            name = self.question("Username: ")
            self.tell(log + "".join(f"\x1b[J\x1b[2K\rUsername: {name[:i]}" for i in range(1, len(name) + 1)) + "\r\n")
            password = self.question("Password: ")
            self.tell("\x1b[J\x1b[2K\rPassword: " + "\0" * len(password) + "\r\nAuthenticating ... \r\n")
            if password != "right":
                self.tell("Cannot login:  Incorrect login credentials.\r\n" + log + self.draw(">>> "))
                continue
            if self.question("Two factor code: ") != "123456":
                self.tell("\r\nCannot login:  Incorrect code.\r\n" + self.draw(">>> "))
                continue
            self.tell(f"\r\nAccount {name} was added successfully.\r\n" + self.draw(">>> "))

    @staticmethod
    def draw(text):
        return f"\x1b[J\x1b[2K\r{text} \b" if text.endswith(" ") else f"\x1b[J\x1b[2K\r{text}"

    def question(self, text):
        self.tell(text + self.draw(text))
        return self.hear()

    def tell(self, text):
        data = text.encode()
        size = bytes([len(data)]) if len(data) < 126 else b"\x7e" + len(data).to_bytes(2, "big")
        self.wfile.write(b"\x82" + size + data)
        self.wfile.flush()

    def hear(self):
        """Reads one short line from the page."""
        head = self.rfile.read(2)
        if len(head) < 2 or head[0] & 15 == 8:
            return ""
        mask = self.rfile.read(4)
        return bytes(b ^ mask[i % 4] for i, b in enumerate(self.rfile.read(head[1] & 127))).decode().rstrip("\n")

    def live(self):
        """Holds the connection open. Without it, the app thinks that it can't reach the server."""
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        self.wfile.write(f"event: state\ndata: {json.dumps(state)}\n\n".encode())
        try:
            while True:
                self.wfile.write(b":\n\n")
                self.wfile.flush()
                time.sleep(5)
        except OSError:
            pass  # The app left.

    def answer(self):
        if self.path == SIGN_IN + "socket":
            return self.socket()
        if self.path == SIGN_IN + "account":
            return self.send(200, "application/json", b'{"address": "me@proton.example"}')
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
        if signed_in and self.path == "/v1/live":
            return self.live()
        good = {"path": SIGN_IN} if self.path == "/v1/sign-in/proton" else state
        if signed_in and self.path == "/v1/git":
            # scripts/phone_test.sh starts the SSH server that reads this file.
            Path(os.environ["PHONE_KEYS"]).write_text(body["key"] + "\n")
            good = {"address": os.environ["NOTES_ADDRESS"], "branch": "main", "ready": True}
        self.send(200 if signed_in else 401, "application/json", json.dumps(good if signed_in else {"problem": "wrong token"}).encode())

    do_GET = do_POST = do_PUT = answer


server = ThreadingHTTPServer(("", 8099), Server)
server.daemon_threads = True
server.serve_forever()
