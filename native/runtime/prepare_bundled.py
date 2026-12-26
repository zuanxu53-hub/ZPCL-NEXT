#!/usr/bin/env python3
"""把锁定的 Android ARM64 JRE（tar.xz）转换成 APK 资产：确定性 ZIP + 逐文件 SHA-256 索引。

只改打包方式：不修改任何 JVM/库/模块映像的字节。省略 man/；包内的相对符号链接
（只允许指向包内文件）展开为原文副本，因为 APK 资产和 RuntimeArchive 都不接受链接。
用法：python native/runtime/prepare_bundled.py   （输入在 native/runtime/vendor/）
"""
import hashlib, io, json, re, sys, tarfile, zipfile, posixpath
from pathlib import Path

HERE = Path(__file__).resolve().parent
ASSETS = HERE.parent.parent / 'app/src/main/assets/runtime'
LOCK = HERE / 'bundled.lock.json'
TOKEN = re.compile(r'[A-Za-z0-9_+.\-]{1,100}')
EPOCH = (1980, 1, 1, 0, 0, 0)


def safe(name):
    parts = name.split('/')
    return 1 <= len(name) <= 230 and len(parts) <= 12 and all(TOKEN.fullmatch(p) and not p.startswith('.') for p in parts)


def build(major, spec):
    src = HERE / 'vendor' / spec['asset_name']
    data = src.read_bytes()
    if hashlib.sha256(data).hexdigest() != spec['asset_sha256'] or len(data) != spec['asset_size']:
        sys.exit(f'jre{major}: 输入与锁定摘要不符')
    tar = tarfile.open(fileobj=io.BytesIO(data), mode='r:xz')
    members = {m.name[2:] if m.name.startswith('./') else m.name: m for m in tar.getmembers()}
    files = {}

    def resolve(name, depth=0):
        m = members.get(name)
        if m is None or depth > 8:
            raise SystemExit(f'jre{major}: 悬空链接 {name}')
        if m.isfile():
            return tar.extractfile(m).read()
        if m.issym():
            target = posixpath.normpath(posixpath.join(posixpath.dirname(name), m.linkname))
            if target.startswith('../') or target.startswith('/'):
                raise SystemExit(f'jre{major}: 链接越界 {name}')
            return resolve(target, depth + 1)
        raise SystemExit(f'jre{major}: 不支持的成员 {name}')

    for name, m in sorted(members.items()):
        if not name or name.startswith('man/') or name == 'man' or m.isdir():
            continue
        if m.issym() and members.get(posixpath.normpath(posixpath.join(posixpath.dirname(name), m.linkname)), m).isdir():
            continue
        if not safe(name) and posixpath.basename(name).startswith('fontconfig.'):
            print(f'  jre{major}: 跳过桌面平台字体配置 {name}')
            continue
        if not safe(name):
            raise SystemExit(f'jre{major}: 不安全的路径 {name}')
        files[name] = resolve(name)

    lines = [f'{hashlib.sha256(b).hexdigest()}\t{len(b)}\t{n}' for n, b in sorted(files.items())]
    index = ('\n'.join(lines) + '\n').encode('ascii')
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w') as z:
        for name, blob in sorted(files.items()):
            info = zipfile.ZipInfo(name, EPOCH)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            z.writestr(info, blob, compresslevel=9)
    raw = out.getvalue()
    (ASSETS / f'jre{major}-arm64.zip').write_bytes(raw)
    (ASSETS / f'jre{major}-arm64.index').write_bytes(index)
    spec['derived'] = {
        'index_sha256': hashlib.sha256(index).hexdigest(), 'regular_files': len(files),
        'expanded_size': sum(len(b) for b in files.values()),
        'zip_size': len(raw), 'zip_sha256': hashlib.sha256(raw).hexdigest(),
    }
    print(major, spec['derived'])


def main():
    lock = json.loads(LOCK.read_text(encoding='utf-8'))
    for major, spec in lock['runtimes'].items():
        build(major, spec)
    LOCK.write_text(json.dumps(lock, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    main()
