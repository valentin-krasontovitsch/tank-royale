#!/usr/bin/env python3
"""
HTTP server for receiving bot uploads from push-bot.sh.

Files are written to --bots-dir preserving relative paths.
Scripts (.py, .sh, .cmd, .bat) are made executable automatically.

Usage:
    python3 bot-upload-server.py [--bots-dir ./bots] [--port 8888]
"""
import argparse
import os
from http.server import BaseHTTPRequestHandler, HTTPServer

EXECUTABLE_EXTENSIONS = {".py", ".sh", ".cmd", ".bat"}


class UploadHandler(BaseHTTPRequestHandler):
    bots_dir: str = "."

    def do_POST(self):
        if not self.path.startswith("/upload/"):
            self.send_error(400, "Expected path: /upload/<bot-name>/<relative-file-path>")
            return

        rel = self.path[len("/upload/"):]
        if not rel or "/" not in rel:
            self.send_error(400, "Path must be /upload/<bot-name>/<file>")
            return

        dest = os.path.join(self.bots_dir, rel)
        bots_abs = os.path.realpath(self.bots_dir)
        dest_abs = os.path.realpath(dest)
        if not dest_abs.startswith(bots_abs + os.sep):
            self.send_error(403, "Path traversal denied")
            return

        os.makedirs(os.path.dirname(dest_abs), exist_ok=True)

        length = int(self.headers.get("Content-Length", 0))
        data = self.rfile.read(length)
        with open(dest_abs, "wb") as f:
            f.write(data)

        if os.path.splitext(dest_abs)[1].lower() in EXECUTABLE_EXTENSIONS:
            os.chmod(dest_abs, 0o755)

        print(f"  ✓ {rel}")
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b"OK\n")

    def log_message(self, fmt, *args):
        pass  # suppress noisy per-request logs


def main():
    parser = argparse.ArgumentParser(description="Bot upload server for Tank Royale tournament")
    parser.add_argument("--bots-dir", default="./bots",
                        help="Directory to store uploaded bots (default: ./bots)")
    parser.add_argument("--port", type=int, default=8888,
                        help="Port to listen on (default: 8888)")
    args = parser.parse_args()

    bots_dir = os.path.abspath(args.bots_dir)
    os.makedirs(bots_dir, exist_ok=True)
    UploadHandler.bots_dir = bots_dir

    print(f"🤖 Bot upload server listening on :{args.port}")
    print(f"   Storing bots in: {bots_dir}")
    print(f"   Press Ctrl+C to stop.\n")

    try:
        HTTPServer(("", args.port), UploadHandler).serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
