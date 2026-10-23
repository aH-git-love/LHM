"""Windows 单文件 EXE：7z 自解压 + 自动跑。

ImgExtract-win64.exe 双击 = 解压到 %LOCALAPPDATA%\ImgExtract\<hash> -> 跑 ImgExtract.cmd
第一次双击解压（几秒），之后双击直接启动。

exe 带一个 config.txt（7z SFX 用）控制：
  ;@Install@UTF-8!
  Title=...
  RunProgram="ImgExtract.cmd"
  ;@InstallEnd@
"""
import base64
import hashlib
import io
import os
import struct
import subprocess
import sys
import zipfile

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

SFX = r'C:\Program Files\7-Zip\7z.sfx'
DIST = r'<repo>\image-extract\desktop\dist'
STAGE = r'<repo>\image-extract\desktop\build\exe_stage'
OUT = os.path.join(DIST, 'ImgExtract-win64.exe')

# 启动器：解压后由 SFX 调用，负责起 GUI 或透传参数
LAUNCHER = r'''@echo off
setlocal EnableDelayedExpansion
set HERE=%~dp0
set JAVA=%HERE%jre\bin\java.exe
if not exist "%JAVA%" (
  if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set JAVA=%JAVA_HOME%\bin\java.exe
)
if not exist "%JAVA%" (
  where java >nul 2>nul && set JAVA=java
)
if not exist "%JAVA%" (
  echo [ImgExtract] 没找到 Java 17+，请安装：https://adoptium.net
  pause
  exit /b 1
)
if "%~1"=="" (
  start "" "%JAVA%" -Dfile.encoding=UTF-8 -jar "%HERE%lib\ImgExtract.jar" gui
) else (
  "%JAVA%" -Dfile.encoding=UTF-8 -jar "%HERE%lib\ImgExtract.jar" %*
  if errorlevel 1 pause
)
'''


def main():
    if not os.path.isfile(SFX):
        print('找不到', SFX); return 1

    # 1. 把目录版内容整理到 staging
    import shutil
    shutil.rmtree(STAGE, ignore_errors=True)
    os.makedirs(STAGE)

    z = os.path.join(DIST, 'ImgExtract-windows-x64.zip')
    if not os.path.isfile(z):
        print('缺目录包，先跑 package_all.sh'); return 1
    with zipfile.ZipFile(z) as zf:
        zf.extractall(STAGE)
    print('解出', sum(len(f) for _, _, f in os.walk(STAGE)), '个文件')

    # 2. 换成带 pause/exit 逻辑的启动器
    with open(os.path.join(STAGE, 'ImgExtract.cmd'), 'w', encoding='utf-8', newline='\r\n') as f:
        f.write(LAUNCHER)

    # 3. 7z 压缩（固实 + 高压缩）
    inner7z = os.path.join(DIST, '_inner.7z')
    if os.path.exists(inner7z):
        os.remove(inner7z)
    r = subprocess.run([r'C:\Program Files\7-Zip\7z.exe', 'a', '-t7z', '-mx=9',
                        '-m0=LZMA2', inner7z, STAGE + '\\*'],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    print('7z:', r.stdout.strip().splitlines()[-1] if r.stdout.strip() else r.stderr[:200])
    print('  7z 体积 %.1f MB' % (os.path.getsize(inner7z) / 1048576))

    # 4. 拼 SFX + config + 7z
    cfg = (';@Install@UTF-8!\r\n'
           'Title="ImgExtract 直链镜像提取工具"\r\n'
           'BeginPrompt="ImgExtract\\n\\n首次运行会解压到 %LOCALAPPDATA%\\\\ImgExtract\\\\app，之后双击直接启动。"\r\n'
           'Progress="yes"\r\n'
           'Directory=LOCALAPPDATA\\\\ImgExtract\\\\app\r\n'
           'ExecuteFile="ImgExtract.cmd"\r\n'
           ';@InstallEnd@\r\n')
    with open(OUT, 'wb') as out:
        out.write(open(SFX, 'rb').read())
        out.write(cfg.encode('utf-8'))
        out.write(open(inner7z, 'rb').read())
    size = os.path.getsize(OUT)
    print('EXE: %s  %.1f MB' % (OUT, size / 1048576))
    os.remove(inner7z)

    # 5. 校验：从尾部找 7z 签名
    with open(OUT, 'rb') as f:
        f.seek(max(0, size - 32))
        tail = f.read(32)
    print('尾部含 7z 头:', b'7z\xbc\xaf\x27\x1c' in tail)
    return 0


if __name__ == '__main__':
    sys.exit(main())
