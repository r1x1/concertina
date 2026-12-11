"""Serve the UI review and store feedback outside the checkout."""

import argparse
from contextlib import closing
import json
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import os
from pathlib import Path
import sqlite3
from urllib.parse import urlsplit


ROOT = Path(__file__).resolve().parents[1] / "docs" / "ui-review"
STATE_DIR = Path(os.environ.get("XDG_STATE_HOME") or Path.home() / ".local" / "state")
DEFAULT_DB = STATE_DIR / "concertina" / "ui-review.sqlite3"


class ReviewHandler(SimpleHTTPRequestHandler):
    def __init__(self, *args, database, **kwargs):
        self.database = database
        super().__init__(*args, directory=str(ROOT), **kwargs)

    def handle(self):
        try:
            super().handle()
        except (BrokenPipeError, ConnectionResetError):
            # Browsers cancel image requests when a reviewer leaves a tab or page.
            pass

    def reply(self, status, payload):
        data = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def end_headers(self):
        self.send_header("Cache-Control", "no-cache")
        super().end_headers()

    def do_GET(self):
        if urlsplit(self.path).path != "/api/feedback":
            super().do_GET()
            return
        with closing(sqlite3.connect(self.database)) as conn:
            rows = conn.execute("SELECT id, decision, notes, version FROM feedback")
            self.reply(200, {key: dict(decision=decision, notes=notes, version=version)
                             for key, decision, notes, version in rows})

    def do_POST(self):
        if self.path != "/api/feedback":
            self.send_error(404)
            return
        origin = self.headers.get("Origin")
        if origin and urlsplit(origin).netloc != self.headers.get("Host"):
            self.reply(403, {"error": "Open this review page again to save."})
            return
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if self.headers.get_content_type() != "application/json" or not 0 < length <= 64_000:
                raise ValueError
            entry = json.loads(self.rfile.read(length))
            key, decision, notes, version = (entry[k] for k in ("id", "decision", "notes", "version"))
            proposals = json.loads((ROOT / "proposals.json").read_text())
            if (key not in [item["id"] for item in proposals]
                or decision not in ("pending", "approved", "declined")
                or not isinstance(notes, str) or len(notes) > 4000
                or type(version) is not int or version < 0):
                raise ValueError
        except (TypeError, ValueError, KeyError):
            self.reply(400, {"error": "Check the change and keep notes under 4,001 characters."})
            return
        with closing(sqlite3.connect(self.database)) as conn, conn:
            conn.execute("BEGIN IMMEDIATE")
            row = conn.execute("SELECT version FROM feedback WHERE id = ?", (key,)).fetchone()
            if version != (row[0] if row else 0):
                self.reply(409, {"error": "This review was updated elsewhere. Reload to see the saved feedback."})
                return
            conn.execute("INSERT OR REPLACE INTO feedback VALUES (?, ?, ?, ?)", (key, decision, notes, version + 1))
        self.reply(200, dict(decision=decision, notes=notes, version=version + 1))


def review_server(port, database, bind="127.0.0.1"):
    database.parent.mkdir(parents=True, exist_ok=True)
    with closing(sqlite3.connect(database)) as conn, conn:
        conn.execute("""CREATE TABLE IF NOT EXISTS feedback (
            id TEXT PRIMARY KEY, decision TEXT NOT NULL, notes TEXT NOT NULL, version INTEGER NOT NULL
        )""")
    return ThreadingHTTPServer((bind, port), partial(ReviewHandler, database=database))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8090)
    parser.add_argument("--bind", default="127.0.0.1")
    parser.add_argument("--database", type=Path, default=DEFAULT_DB)
    args = parser.parse_args()
    with review_server(args.port, args.database, args.bind) as server:
        print(f"UI review at http://{args.bind}:{server.server_port}/", flush=True)
        server.serve_forever()
