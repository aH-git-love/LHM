#!/bin/bash
# WSL PC 端完整测试: 部署工具 -> 起 Range 服务器 -> 全命令验证
REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -u
export PYTHONIOENCODING=utf-8
cd .

echo "===== [PC-WSL] 部署工具 ====="
cp $REPO_ROOT/direct_img_extract.py $REPO_ROOT/fat32.py $REPO_ROOT/test_range_server.py $REPO_ROOT/mbr_test.img $REPO_ROOT/gpt_test.img $REPO_ROOT/iso_test.img .
ls -la

echo "===== [PC-WSL] 启动 Range 服务器(0.0.0.0:18081) ====="
python3 test_range_server.py 18081 >server.log 2>&1 &
SRV=$!
sleep 2
curl -s -o /dev/null -w "range-check status=%{http_code}\n" -H "Range: bytes=0-0" http://127.0.0.1:18081/mbr_test.img

echo "===== [PC-WSL] list: MBR(5分区) ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img list | grep -E "分区表|\[ 0\]|\[ 4\]|文件系统"

echo "===== [PC-WSL] list: GPT(CRC校验) ====="
python3 direct_img_extract.py http://127.0.0.1:18081/gpt_test.img list | grep -E "GPT 头|EFI|LINUX"

echo "===== [PC-WSL] iso 卷描述符 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/iso_test.img iso

echo "===== [PC-WSL] extract 分区3(19MB 逻辑分区) ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img extract 3 -o p3.img 2>&1 | tail -3
python3 - <<'PY'
with open('$REPO_ROOT/mbr_test.img','rb') as f:
    f.seek(126976*512); src = f.read(38912*512)
with open('p3.img','rb') as f: ext = f.read()
print('[PC-WSL] 分区3 一致:', src == ext, len(ext))
PY

echo "===== [PC-WSL] file: FAT32 根目录文件 ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 0 /BIGFILE.BIN -o big.bin 2>&1 | tail -2
python3 - <<'PY'
big = bytes(((i*7+13) % 251) for i in range(300000))
print('[PC-WSL] BIGFILE 一致:', open('big.bin','rb').read() == big)
PY

echo "===== [PC-WSL] file: 子目录文件 + --ls ====="
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 0 /TOOLS/SETUP.INI -o setup.ini 2>&1 | tail -2
python3 direct_img_extract.py http://127.0.0.1:18081/mbr_test.img file 0 /TOOLS --ls 2>&1 | tail -4

echo "===== [PC-WSL] 异常路径: 不支持Range(200全量) / 404 ====="
python3 - <<'PY' 2>&1 | tail -4
import http.server, threading, socketserver
class NoRange(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        data = open('./mbr_test.img','rb').read()
        self.send_response(200); self.send_header('Content-Length', str(len(data))); self.end_headers()
        self.wfile.write(data)
    def log_message(self, *a): pass
srv = socketserver.TCPServer(('127.0.0.1', 18082), NoRange)
threading.Thread(target=srv.serve_forever, daemon=True).start()
import sys; sys.path.insert(0, '.')
try:
    from direct_img_extract import RemoteImage, RemoteImageError
    RemoteImage('http://127.0.0.1:18082/mbr_test.img')
    print('BUG: 不应到达这里')
except RemoteImageError as e:
    print('[PC-WSL] 不支持Range -> 正确拒绝:', str(e)[:40])
try:
    RemoteImage('http://127.0.0.1:18081/nonexist.img')
except RemoteImageError as e:
    print('[PC-WSL] 404 -> 正确报错:', str(e)[:40])
PY

echo "===== [PC-WSL] 服务器流量统计 ====="
curl -s http://127.0.0.1:18081/stats
echo ""
echo "===== [PC-WSL] 清理 ====="
kill $SRV 2>/dev/null
echo "PC-WSL 全部完成"
