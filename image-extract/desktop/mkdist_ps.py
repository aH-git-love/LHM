"""Windows 单文件自解压启动器 ImgExtract-win64.exe

一个 exe，双击：
  1. 首次运行解压到 %LOCALAPPDATA%\ImgExtract\app_<md5前缀>
  2. 之后直接复用，不再解压
  3. 有参数 -> 命令行；无参数 -> GUI
不装、不要管理员、不写注册表、不留快捷方式。

结构：PowerShell 启动器（文本）+ zip 载荷。
启动器负责解压 + 调 ImgExtract.cmd。
"""
import hashlib
import io
import os
import sys
import zipfile

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

DIST = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'dist')
STAGE = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'build', 'exe_stage')
OUT = os.path.join(DIST, 'ImgExtract-win64.exe')

# 启动器：PowerShell 脚本，UTF-8 + BOM 保存成 .ps1 附件不行，
# 这里直接把整个启动器当 exe 的"头部"，用 cmd 的扩展语法找自己。
# 做法：exe 是 文本头(PS) + 二进制载荷。Windows 双击 exe 走的是 cmd 的关联，
# 所以头部写成 bat/PS 混合：用 powershell -Command 从同一文件读载荷。
LAUNCHER = r'''<#
.SYNOPSIS
  ImgExtract Windows 单文件启动器
.DESCRIPTION
  本文件既是 PowerShell 脚本（.ps1 内容），也内嵌 zip 载荷。
  从开始菜单 / 命令行 / 资源管理器双击都能跑。
#>
param([Parameter(ValueFromRemainingArguments=$true)][string[]]$Args)

$ErrorActionPreference = 'Stop'
$me = $MyInvocation.MyCommand.Path
if (-not $me) { $me = [System.Diagnostics.Process]::GetCurrentProcess().MainModule.FileName }

# --- 从本文件尾部切出 zip ---
$bytes = [System.IO.File]::ReadAllBytes($me)
$sig = [byte[]](0x50,0x4B,0x05,0x06)   # End Of Central Directory
$eocd = -1
for ($i = $bytes.Length - 22; $i -ge 0; $i--) {
    $ok = $true
    for ($j = 0; $j -lt 4; $j++) { if ($bytes[$i+$j] -ne $sig[$j]) { $ok = $false; break } }
    if ($ok) { $eocd = $i; break }
}
if ($eocd -lt 0) { Write-Host '[-] 内嵌数据损坏'; exit 1 }
$payload = New-Object byte[] ($bytes.Length - $eocd)
[Array]::Copy($bytes, $eocd, $payload, 0, $payload.Length)

# --- 解压到 %LOCALAPPDATA%\ImgExtract\<hash> ---
$hash = (Get-FileHash -InputStream ([System.IO.MemoryStream]::new($bytes)) -Algorithm MD5).Hash.Substring(0,10)
$base = Join-Path $env:LOCALAPPDATA "ImgExtract\$hash"
$marker = Join-Path $base '.ok'
if (-not (Test-Path $marker)) {
    Write-Host "[.] 首次运行，解压到 $base ..."
    if (Test-Path $base) { Remove-Item $base -Recurse -Force }
    New-Item -ItemType Directory -Path $base -Force | Out-Null
    $tmp = Join-Path $env:TEMP "ImgExtract_$hash.zip"
    [System.IO.File]::WriteAllBytes($tmp, $payload)
    Expand-Archive -LiteralPath $tmp -DestinationPath $base -Force
    Remove-Item $tmp -Force
    New-Item -ItemType File -Path $marker -Force | Out-Null
}

# --- 找 java ---
$jar = Join-Path $base 'lib\ImgExtract.jar'
$javaw = Join-Path $base 'jre\bin\javaw.exe'
$java  = Join-Path $base 'jre\bin\java.exe'
if (-not (Test-Path $javaw)) { $javaw = $java }
if (-not (Test-Path $java)) {
    if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { $java = "$env:JAVA_HOME\bin\java.exe" }
    else {
        $c = Get-Command java -ErrorAction SilentlyContinue
        if ($c) { $java = $c.Source } else {
            Write-Host '[-] 需要 Java 17+：https://adoptium.net'
            Read-Host '按回车退出'
            exit 1
        }
    }
}

# --- 跑 ---
if ($Args.Count -eq 0) {
    if (Test-Path $javaw) {
        Start-Process -FilePath $javaw -ArgumentList '-Dfile.encoding=UTF-8','-jar',"`"$jar`"",'gui'
    } else {
        Start-Process -FilePath $java -ArgumentList '-Dfile.encoding=UTF-8','-jar',"`"$jar`"",'gui'
    }
    exit 0
}
& $java -Dfile.encoding=UTF-8 -jar $jar @Args
exit $LASTEXITCODE
'''


def main():
    if not os.path.isdir(STAGE):
        print('缺 staging，先跑 package_all.sh')
        return 1
    with zipfile.ZipFile(io.BytesIO(), 'w') as _:
        pass
    buf = io.BytesIO()
    n = 0
    with zipfile.ZipFile(buf, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for root, dirs, files in os.walk(STAGE):
            dirs.sort()
            for f in sorted(files):
                full = os.path.join(root, f)
                rel = os.path.relpath(full, STAGE)
                z.write(full, rel.replace(os.sep, '/'))
                n += 1
    payload = buf.getvalue()
    print('zip 载荷: %d 文件, %.1f MB' % (n, len(payload) / 1048576))

    head = LAUNCHER.replace("'", '"').encode('utf-8') if False else LAUNCHER.encode('utf-8')
    with open(OUT, 'wb') as f:
        f.write(head)
        f.write(payload)
    size = os.path.getsize(OUT)
    print('EXE: %s  %.1f MB' % (OUT, size / 1048576))
    return 0


if __name__ == '__main__':
    sys.exit(main())
