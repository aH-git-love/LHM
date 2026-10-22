#!/bin/bash
set -u
cd .
echo "=== 起一个不支持 Range 的服务器(200 全量) ==="
cat > /tmp/norange_srv.py << 'EOF'
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def do_HEAD(self):
        self.send_response(200); self.send_header('Content-Length', str(len(open('./mbr_test.img','rb').read()))); self.end_headers()
    def do_GET(self):
        data = open('./mbr_test.img','rb').read()
        self.send_response(200); self.send_header('Content-Length', str(len(data))); self.end_headers()
        self.wfile.write(data)
    def log_message(self, *a): pass
HTTPServer(('127.0.0.1', 18082), H).serve_forever()
EOF
setsid nohup python3 /tmp/norange_srv.py > /tmp/norange.log 2>&1 &
sleep 1
echo "=== 测试: 应拒绝并提示不支持 Range ==="
python3 direct_img_extract.py "http://127.0.0.1:18082/mbr_test.img" list 2>&1 | tail -3
echo ""
echo "=== 关掉 no-range 服务器 ==="
pkill -f norange_srv.py
echo "done"