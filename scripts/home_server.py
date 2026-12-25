"""A stand-in for the user's server in the phone test. It has no certificate, like a server on a private network."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

state = {"at": 1, "chat": {"id": "c1", "messages": []}}


class Server(BaseHTTPRequestHandler):
    def answer(self):
        size = int(self.headers.get("Content-Length") or 0)
        body = json.loads(self.rfile.read(size)) if size else {}
        signed_in = self.headers["Authorization"] == "Bearer a token"
        if signed_in and body.get("do") == "say":
            words = [("USER", body["text"]), ("ASSISTANT", "You have one notebook.")]
            state["chat"]["messages"] = [{"role": role, "text": text} for role, text in words]
            state["at"] += 1
        self.send_response(200 if signed_in else 401)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(state if signed_in else {"problem": "wrong token"}).encode())

    do_GET = do_POST = do_PUT = answer


ThreadingHTTPServer(("", 8099), Server).serve_forever()
