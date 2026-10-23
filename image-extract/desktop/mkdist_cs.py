import io
import os
import subprocess
import sys
import zipfile

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

DESKTOP = r'<repo>\image-extract\desktop'
DIST = os.path.join(DESKTOP, 'dist')
OUT = os.path.join(DIST, 'ImgExtract-win64.exe')

ZIP_SRC = os.path.join(DIST, 'ImgExtract-win64-portable.zip')

# C# 启动器：嵌入 zip，跑起来解到 %LOCALAPPDATA%\ImgExtract\app_<hash> 再调 ImgExtract.cmd
CS = r'''
using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Security.Cryptography;
using System.Collections.Generic;

static class Program
{
    static int Main(string[] args)
    {
        try
        {
            string me = Process.GetCurrentProcess().MainModule.FileName;
            byte[] all = File.ReadAllBytes(me);
            string hash;
            using (var md5 = MD5.Create())
            {
                byte[] h = md5.ComputeHash(all);
                var sb = new StringBuilder();
                foreach (var b in h) sb.Append(b.ToString("x2"));
                hash = sb.ToString().Substring(0, 10);
            }

            string base_ = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "ImgExtract", "app_" + hash);
            string marker = Path.Combine(base_, ".ok");

            if (!File.Exists(marker))
            {
                Console.WriteLine("[.] 首次运行，解压到 " + base_ + " ...");
                if (Directory.Exists(base_))
                    Directory.Delete(base_, true);
                Directory.CreateDirectory(base_);

                // 从 exe 尾部找 zip: End Of Central Directory 签名 PK\x05\x06
                byte[] sig = new byte[] { 0x50, 0x4B, 0x05, 0x06 };
                int eocd = -1;
                for (int i = all.Length - 22; i >= 0; i--)
                {
                    bool ok = true;
                    for (int j = 0; j < 4; j++)
                    {
                        if (all[i + j] != sig[j]) { ok = false; break; }
                    }
                    if (ok) { eocd = i; break; }
                }
                if (eocd < 0) { Console.WriteLine("[-] 内嵌数据损坏"); return 1; }

                byte[] payload = new byte[all.Length - eocd];
                Array.Copy(all, eocd, payload, 0, payload.Length);

                string tmp = Path.Combine(Path.GetTempPath(), "ImgExtract_" + hash + ".zip");
                File.WriteAllBytes(tmp, payload);
                ZipFile.ExtractToDirectory(tmp, base_);
                File.Delete(tmp);
                File.WriteAllText(marker, "ok");
            }

            string dir = base_;
            string jar = Path.Combine(dir, "lib", "ImgExtract.jar");
            string javaw = Path.Combine(dir, "jre", "bin", "javaw.exe");
            string java = Path.Combine(dir, "jre", "bin", "java.exe");
            if (!File.Exists(javaw)) javaw = java;
            if (!File.Exists(java))
            {
                string jh = Environment.GetEnvironmentVariable("JAVA_HOME");
                if (!string.IsNullOrEmpty(jh) && File.Exists(Path.Combine(jh, "bin", "java.exe")))
                    java = Path.Combine(jh, "bin", "java.exe");
            }
            if (!File.Exists(java))
            {
                try
                {
                    var psi = new ProcessStartInfo("where", "java") { RedirectStandardOutput = true, UseShellExecute = false };
                    var p = Process.Start(psi);
                    string outp = p.StandardOutput.ReadToEnd().Trim();
                    p.WaitForExit();
                    if (!string.IsNullOrEmpty(outp)) java = outp.Split('\n')[0].Trim();
                }
                catch { }
            }
            if (!File.Exists(java))
            {
                Console.WriteLine("[-] 需要 Java 17+：https://adoptium.net");
                Console.ReadLine();
                return 1;
            }

            var jvm = (args.Length == 0 && File.Exists(javaw)) ? javaw : java;
            var list = new List<string>();
            list.Add("-Dfile.encoding=UTF-8");
            list.Add("-jar");
            list.Add(jar);
            if (args.Length == 0) list.Add("gui");
            else list.AddRange(args);

            var info = new ProcessStartInfo(jvm);
            foreach (var s in list) info.ArgumentList.Add(s);
            info.WorkingDirectory = dir;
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


def main():
    if not os.path.isfile(ZIP_SRC):
        print('缺', ZIP_SRC); return 1

    work = os.path.join('C:', os.sep, 'tmp', 'csbuild')
    os.makedirs(work, exist_ok=True)
    cs = os.path.join(work, 'Launcher.cs')
    with open(cs, 'w', encoding='utf-8') as f:
        f.write(CS)

    # 找 csc
    csc = None
    windir = os.environ.get('WINDIR', r'C:\Windows')
    fw = os.path.join(windir, 'Microsoft.NET', 'Framework64')
    if os.path.isdir(fw):
        for v in sorted(os.listdir(fw), reverse=True):
            c = os.path.join(fw, v, 'csc.exe')
            if os.path.isfile(c):
                csc = c
                break
    if not csc:
        print('找不到 csc.exe'); return 1
    print('csc:', csc)

    exe_nores = os.path.join(work, 'launcher.exe')
    r = subprocess.run([csc, '-nologo', '-optimize+', '-target:exe',
                    '-r:System.IO.Compression.dll', '-out:' + exe_nores, cs],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    if r.returncode != 0:
        print('编译失败:', (r.stdout + r.stderr)[:800]); return 1
    print('launcher: %.1f KB' % (os.path.getsize(exe_nores) / 1024))

    # 拼: launcher.exe + zip
    payload = open(ZIP_SRC, 'rb').read()
    with open(OUT, 'wb') as f:
        f.write(open(exe_nores, 'rb').read())
        f.write(payload)
    print('EXE: %s  %.1f MB' % (OUT, os.path.getsize(OUT) / 1048576))
    return 0


if __name__ == '__main__':
    sys.exit(main())
