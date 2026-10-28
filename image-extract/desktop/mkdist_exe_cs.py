"""Windows 单文件自解压 EXE（C# 启动器 + zip 载荷）。

双击 -> 首次解压到 %LOCALAPPDATA%\\ImgExtract\\app_<hash> -> 起 GUI。
之后再双击直接启动。不装、不要管理员、不写注册表。

C# 用系统自带 .NET Framework 4 的 csc 编译，零第三方依赖。
解压用 ZipArchive（System.IO.Compression.dll），不用 FileSystem 那个程序集。
"""
import os
import zipfile
import subprocess
import sys

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, 'dist')
ZIP_SRC = os.path.join(DIST, 'ImgExtract-win64-portable.zip')
OUT = os.path.join(DIST, 'ImgExtract-win64.exe')

CS = r'''using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;

static class Program
{
    static string Quote(string s)
    {
        return "\"" + s.Replace("\"", "\\\"") + "\"";
    }

    static int Main(string[] args)
    {
        try
        {
            string me = Process.GetCurrentProcess().MainModule.FileName;
            string exDir = Path.GetDirectoryName(me);
            byte[] all = File.ReadAllBytes(me);

            string hash;
            using (var md5 = MD5.Create())
            {
                byte[] h = md5.ComputeHash(all);
                var sb = new StringBuilder();
                foreach (byte b in h) sb.Append(b.ToString("x2"));
                hash = sb.ToString().Substring(0, 10);
            }

            // 便携：解压到 exe 同目录的 .ImgExtract_app ，不写 C:\Users\...\AppData
            string dir = Path.Combine(exDir, ".ImgExtract_app_" + hash);
            string marker = Path.Combine(dir, ".ok");

            if (!File.Exists(marker))
            {
                Console.WriteLine("[.] 首次运行，解压到 " + dir + " ...");
                if (Directory.Exists(dir)) Directory.Delete(dir, true);
                Directory.CreateDirectory(dir);

                // 尾部: [zip 数据][8 字节长度 LE][8 字节魔数]
                if (all.Length < 24) { Console.WriteLine("[-] 文件不完整"); return 1; }
                string magic = Encoding.ASCII.GetString(all, all.Length - 8, 8);
                if (magic != "IMGEXT01") { Console.WriteLine("[-] 载荷标记不对"); return 1; }
                long plen = BitConverter.ToInt64(all, all.Length - 16);
                if (plen <= 0 || plen > all.Length - 16) { Console.WriteLine("[-] 载荷长度异常"); return 1; }
                long pstart = all.Length - 16 - plen;

                byte[] payload = new byte[plen];
                Array.Copy(all, pstart, payload, 0, plen);
                using (var ms = new MemoryStream(payload, false))
                using (var zip = new ZipArchive(ms, ZipArchiveMode.Read))
                {
                    foreach (ZipArchiveEntry e in zip.Entries)
                    {
                        if (string.IsNullOrEmpty(e.Name)) continue;
                        string target = Path.Combine(dir, e.FullName.Replace('/', Path.DirectorySeparatorChar));
                        Directory.CreateDirectory(Path.GetDirectoryName(target));
                        e.ExtractToFile(target, true);
                    }
                }
                File.WriteAllText(marker, "ok");
            }

            string jar = Path.Combine(dir, "lib", "ImgExtract.jar");
            string javaw = Path.Combine(dir, "jre", "bin", "javaw.exe");
            string java = Path.Combine(dir, "jre", "bin", "java.exe");
            if (!File.Exists(javaw)) javaw = java;

            if (!File.Exists(java))
            {
                string jh = Environment.GetEnvironmentVariable("JAVA_HOME");
                if (!string.IsNullOrEmpty(jh))
                {
                    string cand = Path.Combine(jh, "bin", "java.exe");
                    if (File.Exists(cand)) java = cand;
                }
            }
            if (!File.Exists(java))
            {
                try
                {
                    var psi = new ProcessStartInfo("where", "java");
                    psi.RedirectStandardOutput = true;
                    psi.UseShellExecute = false;
                    psi.CreateNoWindow = true;
                    var p = Process.Start(psi);
                    string outp = p.StandardOutput.ReadToEnd();
                    p.WaitForExit();
                    foreach (string line in outp.Split(new char[] { '\r', '\n' }))
                    {
                        if (line.Trim().Length > 0) { java = line.Trim(); break; }
                    }
                }
                catch { }
            }
            if (!File.Exists(java))
            {
                Console.WriteLine("[-] 需要 Java 17+：https://adoptium.net");
                Console.ReadLine();
                return 1;
            }

            bool gui = args.Length == 0;
            string exe = (gui && File.Exists(javaw)) ? javaw : java;

            var sb2 = new StringBuilder();
            // 把 exe 所在目录告诉程序，默认输出目录就落在用户放 exe 的那一层
            sb2.Append("-Dfile.encoding=UTF-8 -Dimgextract.home=").Append(Quote(exDir));
            sb2.Append(" -jar ").Append(Quote(jar));
            if (gui) sb2.Append(" gui");
            else foreach (string a in args) sb2.Append(' ').Append(Quote(a));

            var info = new ProcessStartInfo(exe, sb2.ToString());
            // 保留用户当前目录: 相对路径的源和 --out ./out 都按用户所在目录解析
            info.WorkingDirectory = Environment.CurrentDirectory;
            info.UseShellExecute = false;
            var jp = Process.Start(info);
            jp.WaitForExit();
            return jp.ExitCode;
        }
        catch (Exception ex)
        {
            Console.WriteLine("[-] " + ex.Message);
            Console.ReadLine();
            return 1;
        }
    }
}
'''


def find_csc():
    root = os.path.join(os.environ.get('WINDIR', r'C:\Windows'), 'Microsoft.NET', 'Framework64')
    if not os.path.isdir(root):
        root = os.path.join(os.environ.get('WINDIR', r'C:\Windows'), 'Microsoft.NET', 'Framework')
    if os.path.isdir(root):
        for v in sorted(os.listdir(root), reverse=True):
            c = os.path.join(root, v, 'csc.exe')
            if os.path.isfile(c):
                return c
    return None


def ensure_zip():
    """ZIP_SRC 是 package.sh 的产物 (dist/ImgExtract 的 zip)。
    dist/ImgExtract/ 在就直接压一份, 免得必须先跑 package.sh 才能出 exe。"""
    if os.path.isfile(ZIP_SRC):
        return True
    app_dir = os.path.join(DIST, 'ImgExtract')
    if not os.path.isdir(app_dir):
        print('缺 %s , 也没找到 %s' % (ZIP_SRC, app_dir))
        print('先跑: bash package.sh   (会生成 dist/ImgExtract 和 portable.zip)')
        return False
    print('没找到 %s, 现在从 dist/ImgExtract 现场压一个' % os.path.basename(ZIP_SRC))
    with zipfile.ZipFile(ZIP_SRC, 'w', zipfile.ZIP_DEFLATED,
                         compresslevel=9) as z:
        for base, dirs, files in os.walk(app_dir):
            rel_base = os.path.relpath(base, DIST).replace(chr(92), '/')
            if not files and not dirs:
                z.writestr(rel_base + '/', '')
            for f in files:
                full = os.path.join(base, f)
                z.write(full, (rel_base + '/' + f).replace(chr(92), '/'))
    print('  %s  %.1f MB' % (os.path.basename(ZIP_SRC),
                             os.path.getsize(ZIP_SRC) / 1048576.0))
    return True


def main():
    if not ensure_zip():
        return 1

    csc = find_csc()
    if not csc:
        print('找不到 csc.exe')
        return 1
    print('csc:', csc)

    work = os.path.join('C:', os.sep, 'tmp', 'csbuild')
    os.makedirs(work, exist_ok=True)
    cs = os.path.join(work, 'Launcher.cs')
    with open(cs, 'w', encoding='utf-8') as f:
        f.write(CS)

    exe = os.path.join(work, 'launcher.exe')
    if os.path.exists(exe):
        os.remove(exe)
    r = subprocess.run([csc, '-nologo', '-optimize+', '-target:exe', '-out:' + exe,
                        '-r:System.IO.Compression.dll',
                        '-r:System.IO.Compression.FileSystem.dll', cs],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    out = (r.stdout + r.stderr).strip()
    if r.returncode != 0:
        print('编译失败:')
        for line in out.splitlines()[:6]:
            print('   ', line)
        return 1
    print('launcher: %.0f KB' % (os.path.getsize(exe) / 1024))

    import struct
    payload = open(ZIP_SRC, 'rb').read()
    with open(OUT, 'wb') as f:
        f.write(open(exe, 'rb').read())
        f.write(payload)
        f.write(struct.pack('<q', len(payload)))
        f.write(b'IMGEXT01')
    print('EXE: %s  %.1f MB' % (OUT, os.path.getsize(OUT) / 1048576))
    return 0


if __name__ == '__main__':
    sys.exit(main())
