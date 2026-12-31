#!/usr/bin/env python3
"""RUAK Bridge \u2014 lightweight HTTP bridge for Codespace \u2194 Android.

Starts on 0.0.0.0:9876, exposes /healthz and /pairing,
validates POST bodies against .ruak/pairing.pub.
"""

import http.server
import json
import os
import secrets
import signal
import sys
from pathlib import Path

PORT = 9876
if "--port" in sys.argv:
    PORT = int(sys.argv[sys.argv.index("--port") + 1])

WORKSPACE = os.environ.get("CODESPACE_WORKSPACE_FOLDER", "/workspaces/My-Ai-Agent")
PAIRING_DIR = os.path.join(WORKSPACE, ".ruak")
PAIRING_FILE = os.path.join(PAIRING_DIR, "pairing.pub")


def ensure_pairing() -> str:
    os.makedirs(PAIRING_DIR, exist_ok=True)
    if not os.path.isfile(PAIRING_FILE):
        key = secrets.token_hex(32)
        Path(PAIRING_FILE).write_text(key)
        print(f"[ruak-bridge] Generated new pairing key -> {PAIRING_FILE}")
        return key
    return Path(PAIRING_FILE).read_text().strip()


def read_pairing() -> str:
    try:
        return Path(PAIRING_FILE).read_text().strip()
    except Exception:
        return ""


class BridgeHandler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/healthz":
            self._json(200, {"status": "ok", "port": PORT})
        elif self.path == "/pairing":
            self._json(200, {"key": read_pairing()})
        else:
            self._json(404, {"error": "not found"})

    def do_POST(self):
        auth = self.headers.get("X-Pairing-Key", "")
        if auth != read_pairing():
            self._json(403, {"error": "invalid pairing key"})
            return
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(min(length, 1_048_576))  # 1 MB cap
        self._json(200, {"status": "received", "bytes": len(body)})

    def _json(self, code: int, obj: dict):
        payload = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, fmt, *args):
        print(f"[ruak-bridge] {args[0] if args else ''}")


def main():
    ensure_pairing()
    server = http.server.HTTPServer(("0.0.0.0", PORT), BridgeHandler)
    print(f"[ruak-bridge] Listening on 0.0.0.0:{PORT}")
    signal.signal(signal.SIGTERM, lambda *_: (server.shutdown(), sys.exit(0)))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        server.shutdown()


if __name__ == "__main__":
    main()
