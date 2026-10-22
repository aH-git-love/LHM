#!/bin/bash
set -u
echo "=== 1. 本地 Range 服务器状态 ==="
curl -s -m 5 http://127.0.0.1:18081/stats 2>&1 || echo "服务器未响应"
echo ""
echo "=== 2. 测试镜像清单 ==="
ls -la ./*.img 2>/dev/null
echo ""
echo "=== 3. Python 版本 ==="
python3 --version