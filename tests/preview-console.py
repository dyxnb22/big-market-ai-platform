#!/usr/bin/env python3
"""Local UI preview using explicit API fixtures; never connects to platform services.

Run: python3 tests/preview-console.py [port]
Open /login.html and enter any nonempty demo credentials. Writes are unsupported.
"""
import http.server
import json
import sys
from pathlib import Path
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[1]
DIST = ROOT / "dist/big-market-web"
WEB = DIST if DIST.exists() else ROOT / "big-market-web"
RESPONSES = json.loads((ROOT / "tests/e2e/fixtures/console-responses.json").read_text())
VERSION = str(int((WEB / "console.css").stat().st_mtime))


class Preview(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(WEB), **kwargs)

    def end_headers(self):
        self.send_header("Cache-Control", "no-store")
        super().end_headers()

    def json_response(self, data, status=200):
        body = json.dumps(data, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def api_response(self, path):
        key = path.removeprefix("/api/v1")
        if key in RESPONSES:
            self.json_response({"code": "0000", "data": RESPONSES[key]})
        elif key.startswith("/chatbot/usage-bills/"):
            invocation_id = key.split("/")[3]
            bill = next((item for item in RESPONSES["/chatbot/usage-bills"]["items"]
                         if item["invocationId"] == invocation_id), None)
            if not bill:
                self.json_response({"code": "0002", "info": "预览中没有此账单"}, 404)
            elif key.endswith("/result"):
                self.json_response({"code": "0000", "data": {"answer": "这是界面预览的示例回答。"}})
            else:
                self.json_response({"code": "0000", "data": bill})
        else:
            self.json_response({"code": "0002", "info": "界面预览只支持查询，未执行业务操作"}, 400)

    def do_GET(self):
        path = urlparse(self.path).path
        if path.startswith("/api/v1/"):
            return self.api_response(path)
        if path == "/actuator/health":
            return self.json_response({"status": "UP"})
        target = Path(self.translate_path(self.path))
        if target.suffix == ".html" and target.is_file():
            content = target.read_bytes().replace(b"__APP_VERSION__", VERSION.encode())
            if b"<head>" in content:
                content = content.replace(b"<head>", b'<head><script>window.API_BASE_OVERRIDE="/api/v1";</script>')
            elif b'<script src="./config.js' in content:
                content = content.replace(b'<script src="./config.js',
                                          b'<script>window.API_BASE_OVERRIDE="/api/v1";</script><script src="./config.js')
            badge = '<div style="position:fixed;right:12px;bottom:12px;z-index:1000;padding:5px 10px;background:#fff8e9;border:1px solid #eedcaf;border-radius:6px;font:11px sans-serif;color:#87652d;pointer-events:none">界面预览 · 模拟数据</div>'
            content = content.replace(b"</body>", badge.encode() + b"</body>")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(content)))
            self.end_headers()
            self.wfile.write(content)
            return
        super().do_GET()

    def do_POST(self):
        self.rfile.read(int(self.headers.get("Content-Length", 0)))
        path = urlparse(self.path).path
        allowed_reads = {"/auth/login", "/auth/logout"} | {
            key for key in RESPONSES if key.startswith("/raffle/") and "/query_" in key}
        if path.removeprefix("/api/v1") in allowed_reads:
            self.api_response(path)
        else:
            self.json_response({"code": "0002", "info": "界面预览只支持查询，未执行业务操作"}, 400)


port = int(sys.argv[1]) if len(sys.argv) > 1 else 15174
print(f"Fixture-only UI preview: http://127.0.0.1:{port}/login.html", flush=True)
http.server.ThreadingHTTPServer(("127.0.0.1", port), Preview).serve_forever()
