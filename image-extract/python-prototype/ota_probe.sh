import os
#!/bin/bash
set -u
URL = os.environ.get('IMGEXTRACT_OTA_URL', '')  # 用前设这个环境变量
echo "=== 1. HEAD 探测 ==="
curl -sI -m 20 "$URL" | head -20
echo ""
echo "=== 2. Range 探测 (bytes=0-3) ==="
curl -s -m 20 -H "Range: bytes=0-3" -o /tmp/ota_head.bin -w "HTTP %{http_code} 实收 %{size_download} 字节\n" "$URL"
xxd /tmp/ota_head.bin 2>/dev/null | head -2