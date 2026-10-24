"""生成 Windows 单文件 exe 的载荷 stage：jlink 精简 JRE + jar + 启动脚本。

mkdist_exe_cs.py 吃的是 dist/ImgExtract-win64-portable.zip，这个 zip 的顶层
必须是 jlink 运行时的布局 (bin/ lib/ conf/ release) 加 lib/ImgExtract.jar，
而不是 jpackage 的 app-image (runtime/ + app/)。两者体积差一半：
精简 stage 45 MB -> zip 29.8 MB；app-image 130 MB -> zip 45 MB。

用法:
  python mkstage_win.py            # 生成 build/exe_stage 和 dist/ImgExtract-win64-portable.zip
  python mkstage_win.py --zip-only # 只重打 zip
"""
import os
import shutil
import subprocess
import sys
import zipfile

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, 'dist')
BUILD = os.path.join(ROOT, 'build')
STAGE = os.path.join(BUILD, 'exe_stage')
ZIP_OUT = os.path.join(DIST, 'ImgExtract-win64-portable.zip')
JAR = os.path.join(DIST, 'ImgExtract.jar')

# 和已发布产物一致的模块集：图形界面 + http + 压缩所需，别多带
MODULES = ','.join([
    'java.base', 'java.desktop', 'java.logging', 'java.management',
    'java.naming', 'java.net.http', 'java.prefs', 'java.security.jgss',
    'java.security.sasl', 'java.xml', 'java.datatransfer',
    'jdk.crypto.ec', 'jdk.unsupported',
])

CMD = r'''@echo off
set HERE=%~dp0
set JAVA=%HERE%jre\bin\java.exe
set JAVAW=%HERE%jre\bin\javaw.exe
if not exist "%JAVA%" if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set JAVA=%JAVA_HOME%\bin\java.exe
if not exist "%JAVA%" where java >nul 2>nul && set JAVA=java
if not exist "%JAVA%" (
  echo [ImgExtract] 需要 Java 17+: https://adoptium.net
  pause
  exit /b 1
)
if "%~1"=="" (
  start "" "%JAVAW%" -Dfile.encoding=UTF-8 -jar "%HERE%lib\ImgExtract.jar" gui
  exit /b 0
)
"%JAVA%" -Dfile.encoding=UTF-8 -jar "%HERE%lib\ImgExtract.jar" %*
'''

README = '''ImgExtract 直链镜像分区/文件提取工具
=====================================

用法:
  命令行   ./ImgExtract <镜像文件或URL> [选项]
  图形界面 ./ImgExtract gui          (或无参数)

常用:
  ImgExtract super.img --units                看分区列表
  ImgExtract super.img --ls /                  看某个分区根目录
  ImgExtract super.img --get "system/build.prop" --out ./out
  ImgExtract payload.bin --payload             展开 OTA payload
  ImgExtract super.img --all --out ./out       全量提取
  ImgExtract --lsdir D:\\dump                  按目录提取本地文件
  ImgExtract super.img --search boot           镜像内搜索

系统要求:
  自带 jre 的包双击/执行即可, 不需要装 Java。
  只有 jar 的版本需要 Java 17 或更高: https://adoptium.net

支持:
  http/https 直链(需 Range), 本地文件, erofs/ext4/fat32/ntfs,
  GPT/MBR/EBR, Android sparse, VHD/VHDX, LP super.img,
  OTA payload.bin, zip/zip64, tar/tar.gz, 7z,
  bzip2/lzma/lzma2/xz(含 x86 BCJ)
'''


def find_jlink():
    jh = os.environ.get('JAVA_HOME')
    for cand in ([os.path.join(jh, 'bin', 'jlink.exe'), os.path.join(jh, 'bin', 'jlink')] if jh else []):
        if os.path.isfile(cand):
            return cand
    for p in os.environ.get('PATH', '').split(os.pathsep):
        cand = os.path.join(p, 'jlink.exe')
        if os.path.isfile(cand):
            return cand
    return None


def build_stage():
    jlink = find_jlink()
    if not jlink:
        print('找不到 jlink, 请设置 JAVA_HOME 到 JDK 17')
        return False
    if not os.path.isfile(JAR):
        print('缺 %s, 先跑 bash build.sh' % JAR)
        return False

    jre = os.path.join(STAGE, 'jre')
    if os.path.isdir(STAGE):
        shutil.rmtree(STAGE)
    os.makedirs(os.path.join(STAGE, 'lib'), exist_ok=True)

    print('jlink 精简运行时 -> build/exe_stage/jre')
    cmd = [jlink, '--add-modules', MODULES, '--strip-debug',
           '--no-header-files', '--no-man-pages', '--compress=2',
           '--output', jre]
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        print('jlink 失败:', (r.stderr or r.stdout)[:400])
        return False

    shutil.copy2(JAR, os.path.join(STAGE, 'lib', 'ImgExtract.jar'))
    with open(os.path.join(STAGE, 'ImgExtract.cmd'), 'w', encoding='utf-8', newline='\r\n') as f:
        f.write(CMD)
    with open(os.path.join(STAGE, 'README.txt'), 'w', encoding='utf-8', newline='\r\n') as f:
        f.write(README)
    total = sum(os.path.getsize(os.path.join(b, x))
                for b, _, fs in os.walk(STAGE) for x in fs)
    print('stage 完成: %.1f MB' % (total / 1048576.0))
    return True


def build_zip():
    if not os.path.isdir(STAGE):
        print('缺 stage, 先不带 --zip-only 跑一次')
        return False
    os.makedirs(DIST, exist_ok=True)
    if os.path.isfile(ZIP_OUT):
        os.remove(ZIP_OUT)
    n = 0
    with zipfile.ZipFile(ZIP_OUT, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for base, dirs, files in os.walk(STAGE):
            dirs.sort()
            for f in sorted(files):
                full = os.path.join(base, f)
                rel = os.path.relpath(full, STAGE).replace(chr(92), '/')
                z.write(full, rel)
                n += 1
    print('zip 完成: %s  %d 项  %.1f MB'
          % (os.path.basename(ZIP_OUT), n, os.path.getsize(ZIP_OUT) / 1048576.0))
    return True


def main():
    zip_only = '--zip-only' in sys.argv
    if not zip_only and not build_stage():
        return 1
    if not build_zip():
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
