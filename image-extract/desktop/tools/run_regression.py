#!/usr/bin/env python3
"""Compile and run the desktop integration tests against dist/ImgExtract.jar.

Requires JDK 17+ (JAVA_HOME or PATH). Network fixtures bind only to loopback.
Use --gui on an interactive desktop to include the two Swing smoke tests.
"""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time

DESKTOP = Path(__file__).resolve().parents[1]
TESTS = [
    ('FileDiskConcurrencyTest', []),
    ('CoreOutputTest', []),
    ('FlashPackageTest', []),
    ('FlashWorkflowTest', []),
    ('DownloaderTest', []),
    ('DownloadWorkflowTest', []),
    ('RemoteProgressTest', []),
    ('CacheSpeedTest', []),
    ('ContainerSpeedTest', ['4']),
    ('TarReadSpeedTest', ['2']),
    ('ExtractionSpeedTest', []),
    ('TgzGapCancelTest', []),
]
GUI_TESTS = [('CpuGuiSmokeTest', []), ('DownloaderGuiSmokeTest', [])]


def executable(name):
    if os.environ.get('JAVA_HOME'):
        path = Path(os.environ['JAVA_HOME']) / 'bin' / (name + ('.exe' if os.name == 'nt' else ''))
        if path.is_file():
            return str(path)
    path = shutil.which(name)
    if path:
        return path
    raise RuntimeError('Set JAVA_HOME to a JDK 17+ installation')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--gui', action='store_true')
    parser.add_argument('--only', nargs='+', choices=[t[0] for t in TESTS + GUI_TESTS])
    args = parser.parse_args()
    jar = DESKTOP / 'dist' / 'ImgExtract.jar'
    if not jar.is_file():
        parser.error('Build dist/ImgExtract.jar first: bash build.sh')
    build = DESKTOP / 'build' / 'regression'
    classes = build / 'classes'
    temporary = build / 'tmp'
    logs = build / 'logs'
    for path in (classes, temporary, logs):
        path.mkdir(parents=True, exist_ok=True)
    java, javac = executable('java'), executable('javac')
    sources = sorted(str(p) for p in Path(__file__).parent.glob('*.java'))
    with (logs / 'compile.log').open('w', encoding='utf-8') as output:
        result = subprocess.run([javac, '-encoding', 'UTF-8', '--release', '17',
                                 '--add-modules', 'jdk.httpserver', '-cp', str(jar),
                                 '-d', str(classes), *sources], cwd=DESKTOP,
                                stdout=output, stderr=subprocess.STDOUT, timeout=120)
    if result.returncode:
        print('Compilation failed: ' + str(logs / 'compile.log'))
        return result.returncode
    tests = TESTS + (GUI_TESTS if args.gui or args.only else [])
    if args.only:
        tests = [test for test in tests if test[0] in args.only]
    results = []
    for name, arguments in tests:
        started = time.monotonic()
        command = [java, '-Xmx768m', '-XX:-UsePerfData', '-Dfile.encoding=UTF-8',
                   '-Djava.io.tmpdir=' + str(temporary), '-Dimgextract.home=' + str(temporary),
                   '--add-modules', 'jdk.httpserver', '-cp', os.pathsep.join((str(classes), str(jar))),
                   name if name == 'DownloaderTest' else 'com.fj.imgextract.' + name, *arguments]
        with (logs / (name + '.log')).open('w', encoding='utf-8') as output:
            try:
                code = subprocess.run(command, cwd=DESKTOP.parent, stdout=output,
                                      stderr=subprocess.STDOUT, timeout=180).returncode
            except subprocess.TimeoutExpired:
                output.write('\nTIMEOUT after 180 seconds\n')
                code = 124
        elapsed = round(time.monotonic() - started, 3)
        results.append({'test': name, 'exit_code': code, 'seconds': elapsed})
        print(('PASS' if code == 0 else 'FAIL') + f' {name} ({elapsed}s)', flush=True)
    (logs / 'results.json').write_text(json.dumps(results, indent=2) + '\n', encoding='utf-8')
    passed = sum(row['exit_code'] == 0 for row in results)
    print(f'{passed}/{len(results)} desktop suites passed; logs: {logs}', flush=True)
    return int(passed != len(results))


if __name__ == '__main__':
    sys.exit(main())
