"""Servidor de mentira para os testes de rede do iPhone. Só responde o que eles pedem."""

import base64
import hashlib
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

FILES = {}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def reply(self, status, body=b"", headers=()):
        self.send_response(status)
        for name, value in headers:
            self.send_header(name, value)
        if status != 101:
            self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def handle_request(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if self.headers.get("Authorization") != "Bearer certo":
            self.reply(401, json.dumps({"code": "unauthorized", "message": "Entre de novo."}).encode())
        elif self.path == "/v1/ws":
            self.talk()
        elif self.path == "/v1/keys":
            self.reply(200, b'{"remaining": 7}')
        elif "/files/" in self.path and self.command == "PUT":
            FILES[self.path] = body
            self.reply(204)
        elif self.path in FILES:
            self.reply(200, FILES[self.path])
        else:
            self.reply(404, b"{}")

    do_GET = do_PUT = do_POST = handle_request

    def talk(self):
        key = self.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        accept = base64.b64encode(hashlib.sha1(key.encode()).digest()).decode()
        self.reply(101, headers=[("Upgrade", "websocket"), ("Connection", "Upgrade"), ("Sec-WebSocket-Accept", accept)])
        self.close_connection = True
        self.say({"type": "guardian"})
        while True:
            head = self.rfile.read(2)
            if len(head) < 2 or head[0] & 15 == 8:
                return
            size = head[1] & 127
            if size == 126:
                size = int.from_bytes(self.rfile.read(2), "big")
            mask = self.rfile.read(4)
            text = bytes(byte ^ mask[i % 4] for i, byte in enumerate(self.rfile.read(size)))
            if head[0] & 15 == 1:
                request = json.loads(text)
                self.say({"type": "sent", "request_id": request["request_id"], "id": 42, "sent_at": 1})

    def say(self, message):
        data = json.dumps(message, separators=(",", ":")).encode()
        self.wfile.write(bytes([0x81, len(data)]) + data)

    def log_message(self, *_):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 8765), Handler).serve_forever()
