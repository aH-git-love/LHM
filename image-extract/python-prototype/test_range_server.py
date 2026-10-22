#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地 Range 测试服务器: 正确响应 Range 头(206), 用于验证直链提取工具。"""
import os
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = os.path.dirname(os.path.abspath(__file__))
RANGE_RE = re.compile(r"bytes=(\d*)-(\d*)")
TOTAL_SERVED = {"bytes": 0, "requests": 0}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _resolve(self):
        name = self.path.split("?")[0].lstrip("/")
        if not name:
            name = "index.html"
        p = os.path.normpath(os.path.join(ROOT, name))
        if not p.startswith(ROOT) or not os.path.isfile(p):
            return None
        return p

    def do_HEAD(self):
        self._serve(head_only=True)

    def do_GET(self):
        if self.path == "/stats":
            body = ("served_bytes=%d requests=%d" % (TOTAL_SERVED["bytes"], TOTAL_SERVED["requests"])).encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        self._serve(head_only=False)

    def _serve(self, head_only):
        p = self._resolve()
        if p is None:
            self.send_error(404, "not found")
            return
        size = os.path.getsize(p)
        rng = self.headers.get("Range")
        start, end = 0, size - 1
        partial = False
        if rng:
            m = RANGE_RE.match(rng.strip())
            if m:
                s, e = m.group(1), m.group(2)
                if s == "" and e:
                    start = max(0, size - int(e))
                else:
                    start = int(s) if s else 0
                    if e:
                        end = min(int(e), size - 1)
                partial = True
        length = end - start + 1
        if not head_only:   # HEAD 不发 body, 不计入流量统计
            TOTAL_SERVED["bytes"] += length
        TOTAL_SERVED["requests"] += 1
        self.send_response(206 if partial else 200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(length))
        if partial:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.end_headers()
        if head_only:
            return
        with open(p, "rb") as f:
            f.seek(start)
            remaining = length
            while remaining > 0:
                chunk = f.read(min(262144, remaining))
                if not chunk:
                    break
                self.wfile.write(chunk)
                remaining -= len(chunk)

    def log_message(self, fmt, *args):
        pass


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 18080
    bind = "0.0.0.0" if "--bind" in sys.argv and "0.0.0.0" in sys.argv else "127.0.0.1"
    srv = ThreadingHTTPServer((bind, port), Handler)
    print("Range server on http://%s:%d" % (bind, port), flush=True)
    srv.serve_forever()
