"""Fetch and checksum the pinned OpenCode 2.2.6 Android ARM64 engine.

The large adapted engine is intentionally not committed to Git.  This script
downloads the official npm package (or accepts a pre-downloaded archive),
checks the exact engine SHA-256, then runs pack-native-runtime.py, which also
checks the adapted output hash.  It never overwrites a different existing file.
"""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
VERSION = '2.2.6'
UPSTREAM = '6c89b7a12b10812703215910df45bba5304998f744c96b6a9f19ddee0946d9ef'
ADAPTED = '6b6ba0efc603146a9f735d03f0715584a28d3185209deb241bd0827f41a83d36'

def digest(path, algorithm='sha256'):
    result = hashlib.new(algorithm)
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            result.update(chunk)
    return result.hexdigest()

def download(destination):
    url = 'https://registry.npmjs.org/%40opencode%2Fcli-linux-arm64-musl/' + VERSION
    with urllib.request.urlopen(url, timeout=60) as response:
        meta = json.load(response)
    if meta.get('name') != '@opencode/cli-linux-arm64-musl' or meta.get('version') != VERSION:
        raise ValueError('Unexpected npm package metadata')
    dist = meta['dist']; url = dist['tarball']; parsed = urllib.parse.urlparse(url)
    if parsed.scheme != 'https' or parsed.hostname != 'registry.npmjs.org':
        raise ValueError('Unexpected npm package host')
    expected = base64.b64decode(next(x[7:] for x in dist['integrity'].split() if x.startswith('sha512-')), validate=True)
    h = hashlib.sha512(); offset = 0; total = None
    with destination.open('xb') as output:
        while total is None or offset < total:
            request = urllib.request.Request(url, headers={'Accept-Encoding':'identity',
                'Range':f'bytes={offset}-{offset+4*1024*1024-1}'})
            with urllib.request.urlopen(request, timeout=120) as response:
                if response.status == 200 and offset == 0:
                    while chunk := response.read(1024 * 1024):
                        output.write(chunk); h.update(chunk); offset += len(chunk)
                    total = offset
                else:
                    match = re.fullmatch(r'bytes (\d+)-(\d+)/(\d+)',response.headers.get('Content-Range',''))
                    if response.status != 206 or not match or int(match[1]) != offset:
                        raise ValueError('Invalid HTTP range')
                    end, size = int(match[2]), int(match[3])
                    if total is not None and size != total:
                        raise ValueError('Archive size changed during transfer')
                    total = size; remaining = end - offset + 1
                    while remaining:
                        chunk = response.read(min(1024 * 1024, remaining))
                        if not chunk: raise IOError('Incomplete HTTP range')
                        output.write(chunk); h.update(chunk); offset += len(chunk); remaining -= len(chunk)
            print(f'Downloaded {offset}/{total} bytes', flush=True)
    if h.digest() != expected: raise ValueError('npm archive SHA-512 integrity mismatch')

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--archive',type=Path,help='Use an existing official npm .tgz, instead of downloading')
    p.add_argument('--output-dir',type=Path,default=ROOT/'app/src/main/jniLibs/arm64-v8a')
    args=p.parse_args(); out=args.output_dir.resolve(); out.mkdir(parents=True,exist_ok=True)
    target=out/'libopencode.so'
    if target.exists():
        if target.is_file() and digest(target)==ADAPTED:
            print(f'Already present and verified: {target}'); return
        raise FileExistsError(f'Refusing to overwrite a different target: {target}')
    temporary=ROOT/'temporary'; temporary.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='paid-engine-',dir=temporary) as name:
        work=Path(name).resolve()
        if work.parent!=temporary.resolve() or not work.name.startswith('paid-engine-'):
            raise ValueError('Unexpected temporary path')
        archive=args.archive.resolve() if args.archive else work/'engine.tgz'
        if not args.archive: download(archive)
        with tarfile.open(archive,'r:gz') as tar:
            matches=[x for x in tar.getmembers() if x.name=='package/bin/opencode']
            if len(matches)!=1 or not matches[0].isfile() or matches[0].size>1024*1024*1024:
                raise ValueError('Unexpected engine archive content')
            with tar.extractfile(matches[0]) as source, (work/'upstream').open('xb') as output:
                shutil.copyfileobj(source,output,1024*1024)
        if digest(work/'upstream')!=UPSTREAM: raise ValueError('Upstream engine SHA-256 mismatch')
        stage=work/'adapted'
        subprocess.run([sys.executable,str(ROOT/'tools/pack-native-runtime.py'), '--engine-version',VERSION,
                        '--engine-only','--opencode',str(work/'upstream'),'--output',str(stage)],check=True)
        adapted=stage/'libopencode.so'
        if digest(adapted)!=ADAPTED: raise ValueError('Adapted engine SHA-256 mismatch')
        with adapted.open('rb') as source, target.open('xb') as output:
            shutil.copyfileobj(source,output,1024*1024)
        print(f'Installed verified engine: {target}')

if __name__=='__main__': main()
