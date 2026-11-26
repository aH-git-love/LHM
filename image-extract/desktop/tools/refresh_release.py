#!/usr/bin/env python3
"""Refresh only the Linux .run and macOS .zip in desktop/dist.

Default: regenerate packages with the current dist/ImgExtract.jar.
--verify: compare all four embedded JARs with that JAR without writing files.
"""

import argparse
import copy
import gzip
import hashlib
import io
import os
import plistlib
from pathlib import Path, PurePosixPath
import shutil
import stat
import sys
import tarfile
import tempfile
import zipfile


DESKTOP = Path(__file__).resolve().parents[1]
JAR = 'ImgExtract.jar'
LINUX_JAR = 'lib/' + JAR
MAC_JAR = 'ImgExtract.app/Contents/Resources/lib/' + JAR
MAC_PLIST = 'ImgExtract.app/Contents/Info.plist'
VERSION = (DESKTOP / 'VERSION').read_text(encoding='utf-8').strip()
RUN_MARKER = b'__PAYLOAD_BELOW__\n'
MAX_HEADER = 64 * 1024
CHUNK = 1024 * 1024
PACKAGES = tuple('ImgExtract-' + platform + '-' + arch + extension
                 for platform, extension in (('linux', '.run'), ('macos', '.zip'))
                 for arch in ('x64', 'aarch64'))


class ReleaseError(Exception):
    pass


def archive_path(dist, name):
    path = dist / name
    if path.resolve() != path or path.is_symlink() or not path.is_file():
        raise ReleaseError(f'{name}: expected a regular file directly in dist')
    return path


def read_launcher(source):
    head = bytearray()
    while len(head) < MAX_HEADER:
        line = source.readline(MAX_HEADER - len(head))
        if not line:
            break
        head.extend(line)
        if line == RUN_MARKER and head.startswith(b'#!'):
            if source.peek(3)[:3] != b'\x1f\x8b\x08':
                raise ReleaseError('expected gzip immediately after the Linux launcher marker')
            return head
    raise ReleaseError('missing Linux launcher marker')


def stream_sha256(reader):
    digest = hashlib.sha256()
    for chunk in iter(lambda: reader.read(CHUNK), b''):
        digest.update(chunk)
    return digest.hexdigest()


def is_jar(name):
    return PurePosixPath(name).name == JAR


def check_member(found, actual, expected, regular):
    if found or actual != expected or not regular:
        raise ReleaseError('expected one regular ImgExtract.jar at its launcher path')


def copy_run(source_path, output_path, jar):
    with source_path.open('rb') as source, output_path.open('wb') as output:
        output.write(read_launcher(source))
        with tarfile.open(fileobj=source, mode='r|gz') as src, \
                gzip.GzipFile(fileobj=output, mode='wb', mtime=0) as compressed, \
                tarfile.open(fileobj=compressed, mode='w|', format=tarfile.PAX_FORMAT) as dst:
            found = False
            for member in src:
                entry = copy.copy(member)
                entry.pax_headers = member.pax_headers.copy()
                if member.issparse():
                    raise ReleaseError('sparse tar member is outside the supported release layout')
                if is_jar(member.name):
                    check_member(found, str(PurePosixPath(member.name)), LINUX_JAR, member.isfile())
                    found = True
                    entry.size = len(jar)
                    if 'size' in entry.pax_headers:
                        entry.pax_headers['size'] = str(entry.size)
                    dst.addfile(entry, io.BytesIO(jar))
                elif member.isfile():
                    with src.extractfile(member) as reader:
                        dst.addfile(entry, reader)
                else:
                    if member.size != 0:
                        raise ReleaseError('unexpected non-file tar member with data')
                    dst.addfile(entry)
            if not found:
                raise ReleaseError('embedded Linux JAR missing')


def zip_regular(entry):
    mode = stat.S_IFMT(entry.external_attr >> 16)
    return not entry.is_dir() and mode in (0, stat.S_IFREG)


def copy_zip(source_path, output_path, jar):
    with zipfile.ZipFile(source_path) as src, zipfile.ZipFile(output_path, 'w') as dst:
        dst.comment = src.comment
        found = False
        for member in src.infolist():
            entry = copy.copy(member)
            if is_jar(member.filename):
                check_member(found, member.filename, MAC_JAR, zip_regular(member))
                found = True
                dst.writestr(entry, jar)
            elif member.filename == MAC_PLIST:
                metadata = plistlib.loads(src.read(member))
                metadata['CFBundleVersion'] = VERSION
                metadata['CFBundleShortVersionString'] = VERSION
                dst.writestr(entry, plistlib.dumps(metadata, sort_keys=False))
            else:
                # Read through the member object so entry order and duplicate non-JAR names survive.
                with src.open(member) as reader, dst.open(entry, 'w') as writer:
                    shutil.copyfileobj(reader, writer, CHUNK)
                # zipfile assigns default permissions when external_attr is zero.
                entry.external_attr = member.external_attr
        if not found:
            raise ReleaseError('embedded macOS JAR missing')


def run_jar_hash(path):
    found = None
    with path.open('rb') as source:
        read_launcher(source)
        with tarfile.open(fileobj=source, mode='r|gz') as archive:
            for member in archive:
                if is_jar(member.name):
                    check_member(found is not None, str(PurePosixPath(member.name)), LINUX_JAR,
                                 member.isfile() and not member.issparse())
                    with archive.extractfile(member) as reader:
                        found = stream_sha256(reader)
    return found


def zip_jar_hash(path):
    found = None
    with zipfile.ZipFile(path) as archive:
        metadata = plistlib.loads(archive.read(MAC_PLIST))
        if any(metadata.get(key) != VERSION for key in ('CFBundleVersion', 'CFBundleShortVersionString')):
            raise ReleaseError('macOS bundle version mismatch')
        for member in archive.infolist():
            if is_jar(member.filename):
                check_member(found is not None, member.filename, MAC_JAR, zip_regular(member))
                with archive.open(member) as reader:
                    found = stream_sha256(reader)
    return found


def validate(path, expected):
    digest = run_jar_hash(path) if path.suffix == '.run' else zip_jar_hash(path)
    print(f'{path.name}: {digest or "missing"}  {"OK" if digest == expected else "MISMATCH"}')
    return digest == expected


def refresh(dist, packages, jar_path, jar, expected):
    with tempfile.TemporaryDirectory(prefix='.refresh-release-', dir=dist) as temp:
        staged = []
        for source in packages:
            target = Path(temp) / source.name
            try:
                repack = copy_run if source.suffix == '.run' else copy_zip
                repack(source, target, jar)
                shutil.copymode(source, target)
                if not validate(target, expected):
                    raise ReleaseError('staged JAR mismatch')
            except (ReleaseError, OSError, ValueError, EOFError, tarfile.TarError,
                    zipfile.BadZipFile, zipfile.LargeZipFile, RuntimeError) as exc:
                raise ReleaseError(f'{source.name}: {type(exc).__name__}') from None
            staged.append((target, source))
        with jar_path.open('rb') as reader:
            if stream_sha256(reader) != expected:
                raise ReleaseError('dist JAR changed while packages were being staged')
        for target, source in staged:
            try:
                os.replace(target, source)
            except OSError as exc:
                raise ReleaseError(f'{source.name}: replace failed ({type(exc).__name__}); '
                                   'earlier packages may already have been replaced') from None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify', action='store_true', help='verify existing packages without writes')
    args = parser.parse_args()
    try:
        dist = DESKTOP / 'dist'
        if dist.resolve() != dist or not dist.is_dir():
            raise ReleaseError('expected the desktop/dist directory adjacent to tools')
        jar_path = archive_path(dist, JAR)
        packages = [archive_path(dist, name) for name in PACKAGES]
        jar = jar_path.read_bytes()
        if not zipfile.is_zipfile(io.BytesIO(jar)):
            raise ReleaseError('dist/ImgExtract.jar is not a ZIP/JAR')
        expected = hashlib.sha256(jar).hexdigest()
        print(f'{JAR}: {expected}')
        if args.verify:
            matches = 0
            for path in packages:
                try:
                    matches += validate(path, expected)
                except (ReleaseError, OSError, ValueError, EOFError, tarfile.TarError,
                        zipfile.BadZipFile, RuntimeError) as exc:
                    print(f'{path.name}: INVALID ({type(exc).__name__})', file=sys.stderr)
            print(f'{matches}/{len(packages)} package JARs match')
            return int(matches != len(packages))
        refresh(dist, packages, jar_path, jar, expected)
        print(f'{len(packages)} packages refreshed and verified')
        return 0
    except ReleaseError as exc:
        print(str(exc), file=sys.stderr)
        return 1
    except OSError as exc:
        print(f'dist I/O failed ({type(exc).__name__})', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
