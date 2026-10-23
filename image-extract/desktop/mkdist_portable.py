"""Windows 免安装单文件 EXE（IExpress 自解压）。

双击 -> 解压到临时目录 -> 直接起 GUI。不装、不需要管理员、不写注册表。
命令行参数透传给 ImgExtract.cmd。

注意: IExpress 对非 ASCII 路径和 UTF-8 SED 都不友好，所以全部走 ASCII
临时目录 + UTF-16LE 的 SED 文件。
"""
import os
import shutil
import subprocess
import sys

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, 'dist')
STAGE = os.path.join(ROOT, 'build', 'exe_stage')

WORK = os.path.join('C:', os.sep, 'tmp', 'iebuild')
STAGE_A = os.path.join(WORK, 'stage')
SED = os.path.join(WORK, 'iexpress.sed')
TMP_EXE = os.path.join(WORK, 'ImgExtract-portable.exe')
OUT = os.path.join(DIST, 'ImgExtract-win64-portable.exe')

BS = chr(92)
NL = chr(13) + chr(10)
Q = chr(34)


def build_launcher():
    a = []
    a.append('@echo off')
    a.append('set HERE=%~dp0')
    a.append('set JAVA=%HERE%jre' + BS + 'bin' + BS + 'java.exe')
    a.append('set JAVAW=%HERE%jre' + BS + 'bin' + BS + 'javaw.exe')
    a.append('if not exist ' + Q + '%JAVA%' + Q + ' if defined JAVA_HOME if exist ' + Q
             + '%JAVA_HOME%' + BS + 'bin' + BS + 'java.exe' + Q + ' set JAVA=%JAVA_HOME%'
             + BS + 'bin' + BS + 'java.exe')
    a.append('if not exist ' + Q + '%JAVA%' + Q + ' where java >nul 2>nul && set JAVA=java')
    a.append('if not exist ' + Q + '%JAVA%' + Q + ' (')
    a.append('  echo [ImgExtract] 需要 Java 17+: https://adoptium.net')
    a.append('  pause')
    a.append('  exit /b 1')
    a.append(')')
    a.append('if ' + Q + '%~1' + Q + '==' + Q + Q + ' (')
    a.append('  start ' + Q + Q + ' ' + Q + '%JAVAW%' + Q
             + ' -Dfile.encoding=UTF-8 -jar ' + Q + '%HERE%lib' + BS + 'ImgExtract.jar' + Q + ' gui')
    a.append('  exit /b 0')
    a.append(')')
    a.append(Q + '%JAVA%' + Q + ' -Dfile.encoding=UTF-8 -jar ' + Q + '%HERE%lib'
             + BS + 'ImgExtract.jar' + Q + ' %*')
    return NL.join(a) + NL


LAUNCHER = build_launcher()


def write_cmd(path):
    with open(path, 'w', encoding='utf-8', newline='') as f:
        f.write(LAUNCHER)


def collect(stage):
    out = []
    for root, dirs, files in os.walk(stage):
        dirs.sort()
        for f in sorted(files):
            out.append(os.path.relpath(os.path.join(root, f), stage))
    return out


def main():
    if not os.path.isdir(STAGE):
        print('缺 staging，先跑 package_all.sh')
        return 1

    write_cmd(os.path.join(STAGE, 'ImgExtract.cmd'))

    shutil.rmtree(STAGE_A, ignore_errors=True)
    os.makedirs(WORK, exist_ok=True)
    shutil.copytree(STAGE, STAGE_A)
    write_cmd(os.path.join(STAGE_A, 'ImgExtract.cmd'))
    print('ASCII staging:', STAGE_A)

    files = collect(STAGE_A)
    print('文件数:', len(files))

    L = ['[Version]', 'Class=IEXPRESS', 'SEDVersion=3', '[Options]',
         'PackagePurpose=InstallApp', 'ShowInstallProgramWindow=0',
         'HideExtractAnimation=1', 'UseLongFileName=1', 'InsideCompressed=0',
         'CAB_FixedSize=0', 'CAB_ResvCodeSigning=0', 'RebootMode=N',
         'InstallPrompt=', 'DisplayLicense=', 'FinishMessage=',
         'TargetName=' + TMP_EXE, 'FriendlyName=ImgExtract',
         'AppLaunched=ImgExtract.cmd', 'PostInstallCmd=<None>',
         'AdminQuietInstCmd=', 'UserQuietInstCmd=',
         'SourceFiles=SourceFiles', '[Strings]']
    for i, rel in enumerate(files):
        L.append('FILE%d="%s"' % (i, rel.replace('/', BS)))
    L += ['[SourceFiles]', 'SourceFiles0=' + STAGE_A, '[SourceFiles0]']
    for i in range(len(files)):
        L.append('%%FILE%d%%=' % i)
    L.append('')

    with open(SED, 'w', encoding='utf-16', newline='') as f:
        f.write(NL.join(L))
    print('SED:', SED)

    for f in (TMP_EXE, OUT):
        if os.path.exists(f):
            os.remove(f)

    r = subprocess.run(['iexpress.exe', '/N', SED], capture_output=True, text=True,
                       encoding='utf-8', errors='replace', timeout=1800)
    print('iexpress rc =', r.returncode)
    tail = (r.stdout + r.stderr).strip()
    if tail:
        print('   ', tail[-300:])

    if os.path.exists(TMP_EXE):
        os.makedirs(DIST, exist_ok=True)
        shutil.copy2(TMP_EXE, OUT)
        print('EXE: %s  %.1f MB' % (OUT, os.path.getsize(OUT) / 1048576))
    else:
        print('没生成 exe')
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
