"""只在宿主校验与重打包固定的官方 JRE，不运行其程序、不下载、不提取到宿主文件树。"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import struct
import tarfile
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ASSETS = HERE.parents[1] / 'app/src/main/assets/runtime'
LOCK = json.loads((HERE / 'runtime.lock.json').read_text(encoding='utf-8'))
INDEX = 'pojav17-arm64.index'
PACKAGE = 'pojav17-arm64.zip'
LIMIT = 192 << 20
BUF = 256 << 10
LEGAL_LINKS = {'LICENSE', 'ASSEMBLY_EXCEPTION', 'ADDITIONAL_LICENSE_INFO', 'cldr.md'}
TOKEN = re.compile(r'[A-Za-z0-9_+.-]{1,100}\Z')


def check(ok, message):
    if not ok:
        raise ValueError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def file_digest(path):
    with path.open('rb') as reader:
        return hashlib.file_digest(reader, 'sha256').hexdigest()


def checked_path(raw):
    name = raw.removeprefix('./')
    if name == '.':
        return ''
    parts = name.split('/')
    check(len(name) <= 230 and len(parts) <= 12 and
          all(TOKEN.fullmatch(p) and p not in ('.', '..') for p in parts), f'不安全路径：{raw}')
    return name


def keep(name):
    if name.startswith('legal/') or name.startswith('conf/'):
        return True
    if name == 'release' or name == 'bin/java':
        return True
    # 排除发布工程的整个字体覆盖层，而不仅是 .ttf 文件。不重写任何 JVM/模块字节。
    return (name.startswith('lib/') and not name.startswith(('lib/fonts/', 'lib/fontconfig')) and
            name not in ('lib/ct.sym', 'lib/jexec', 'lib/jspawnhelper'))


def elf(name, d):
    check(d[:7] == b'\x7fELF\x02\x01\x01' and struct.unpack_from('<HH', d, 16) == (3, 183),
          f'不是小端 AArch64 共享 ELF：{name}')
    phoff, = struct.unpack_from('<Q', d, 32)
    step, count = struct.unpack_from('<HH', d, 54)
    ph = [struct.unpack_from('<IIQQQQQQ', d, phoff + i * step) for i in range(count)]
    loads = [p for p in ph if p[0] == 1]
    seg, = [p for p in ph if p[0] == 2]
    dynamic = list(struct.iter_unpack('<QQ', d[seg[2]:seg[2] + seg[5]]))
    va, = [v for k, v in dynamic if k == 5]
    base, = [p[2] + va - p[3] for p in loads if p[3] <= va < p[3] + p[5]]
    needed = [d[base + v:d.index(0, base + v)].decode('ascii') for k, v in dynamic if k == 1]
    check('libc.so' in needed and all('.so.' not in lib for lib in needed), f'不是锁定的 Bionic 依赖：{name}')
    check(all(p[7] == 4096 for p in loads), f'PT_LOAD 对齐发生变化：{name}')
    if name == 'bin/java':
        check([d[p[2]:p[2] + p[5]] for p in ph if p[0] == 3] == [b'/system/bin/linker64\0'], '不是 Android 链接器')
    symbol = {'lib/libjli.so': 'JLI_Launch', 'lib/server/libjvm.so': 'JNI_CreateJavaVM'}.get(name)
    if symbol:
        shoff, = struct.unpack_from('<Q', d, 40)
        step, count = struct.unpack_from('<HH', d, 58)
        sections = [struct.unpack_from('<IIQQQQIIQQ', d, shoff + i * step) for i in range(count)]
        syms, = [s for s in sections if s[1] == 11]
        strings = sections[syms[6]]
        table = d[strings[4]:strings[4] + strings[5]]
        records = struct.iter_unpack('<IBBHQQ', d[syms[4]:syms[4] + syms[5]])
        check(any(idx != 0 and attr >> 4 in (1, 2) and table.startswith(symbol.encode() + b'\0', off)
                  for off, attr, _, idx, _, _ in records), f'缺少导出：{symbol}')
    return needed


def prepare(source):
    check(source.stat().st_size == LOCK['size'] and file_digest(source) == LOCK['sha256'],
          '原包大小或 SHA-256 不匹配；只接受锁定的 Pojav 官方 Android ARM64 资产。')
    ASSETS.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='runtime-') as tmp:
        tmp = Path(tmp)
        hashes, notices, links, names, imports = {}, {}, {}, set(), {}
        parcel = tmp / PACKAGE
        package_size = 0
        with zipfile.ZipFile(parcel, 'w', allowZip64=False) as out:
            def add(name, stream, length, retain=False):
                nonlocal package_size
                package_size += length
                check(name not in hashes and length <= 132 << 20 and package_size <= LIMIT, f'输出重复或超限：{name}')
                z = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
                z.create_system = 3
                z.external_attr = 0o100444 << 16
                z.compress_type = zipfile.ZIP_DEFLATED
                z.file_size = length
                h = hashlib.sha256()
                n = 0
                extra = bytearray()
                with out.open(z, 'w') as writer:
                    while data := stream.read(BUF):
                        n += len(data)
                        check(n <= length, '成员越过声明长度')
                        writer.write(data)
                        h.update(data)
                        if retain:
                            extra.extend(data)
                check(n == length, '成员被截断')
                hashes[name] = f'{h.hexdigest()}\t{n}\t{name}\n'
                return bytes(extra)

            with tarfile.open(source, 'r|xz') as tar:
                for m in tar:
                    name = checked_path(m.name)
                    check(name not in names and len(names) < 500, 'tar 成员重复或过多')
                    names.add(name)
                    if m.isdir():
                        continue
                    if m.issym():
                        parts = name.split('/')
                        check(len(parts) == 3 and parts[0] == 'legal' and parts[2] in LEGAL_LINKS and
                              m.linkname == '../java.base/' + parts[2], f'不允许的链接：{name}')
                        links[name] = 'legal/java.base/' + parts[2]
                        continue
                    check(m.isreg() and not m.pax_headers, f'不支持的 tar 类型：{name}')
                    if not keep(name):
                        continue
                    with tar.extractfile(m) as stream:
                        binary = name == 'bin/java' or name.endswith('.so')
                        legal = name.startswith('legal/java.base/')
                        payload = add(name, stream, m.size, binary or legal or name == 'release')
                    if binary:
                        imports[name] = elf(name, payload)
                    if legal:
                        notices[name] = payload
                    if name == 'release':
                        check(all(line in payload.splitlines() for line in (b'JAVA_VERSION="17"', b'OS_ARCH="aarch64"',
                                  b'SOURCE=".:git:ec285598849a"')), 'JDK 版本或源码不符')
            check(len(names) == 439 and len(links) == 208, '不是已审计的归档布局')
            for name, target in sorted(links.items()):
                data = notices[target]
                add(name, io.BytesIO(data), len(data))
            for local, expected in sorted(LOCK['freetype_notices'].items()):
                data = (HERE / 'notices' / local).read_bytes()
                check(digest(data) == expected, f'FreeType 声明被改动：{local}')
                add('legal/nextlab/' + local, io.BytesIO(data), len(data))
            data = (HERE / 'notices/运行时来源.txt').read_text(encoding='utf-8').encode('utf-8')
            add('legal/nextlab/NOTICE.txt', io.BytesIO(data), len(data))
        required = {'bin/java', 'release', 'lib/modules', 'lib/jvm.cfg', 'lib/libjli.so', 'lib/server/libjvm.so',
                    'lib/libjava.so', 'lib/libzip.so', 'conf/security/java.security', 'legal/java.base/LICENSE'}
        check(required <= hashes.keys(), f'缺少必需成员：{required - hashes.keys()}')
        providers = {n.rsplit('/', 1)[-1] for n in imports} | {'libc.so', 'libm.so', 'libdl.so', 'libz.so'}
        for name, deps in imports.items():
            check(set(deps) <= providers, f'无提供方：{name} {set(deps) - providers}')
        index = ''.join(hashes[n] for n in sorted(hashes)).encode('ascii')
        # 逐文件固定，SAF 重压缩不依赖宿主 zlib 版本。索引变化必须重新审计，不自动更新。
        idx_path = ASSETS / INDEX
        derived = LOCK['derived']
        check(digest(index) == derived['index_sha256'] and package_size == derived['expanded_size'] and
              len(hashes) == derived['regular_files'] and len(imports) == derived['elf_objects'], '与已审计的展开内容不符')
        if idx_path.exists():
            check(idx_path.read_bytes().replace(b'\r\n', b'\n') == index, '与项目的已审计索引不符')
        idx_path.write_bytes(index)  # 总是输出 LF；Android 按原始字节验证。
        # 输出与目标位于同一文件系统后再替换，避免中断留下半个 APK 资产。
        import shutil
        with tempfile.NamedTemporaryFile(dir=ASSETS, prefix='.runtime-', delete=False) as staged:
            staged_path = Path(staged.name)
            try:
                with parcel.open('rb') as src:
                    shutil.copyfileobj(src, staged, BUF)
            except BaseException:
                staged.close()
                staged_path.unlink(missing_ok=True)
                raise
        try:
            os.replace(staged_path, ASSETS / PACKAGE)
        finally:
            staged_path.unlink(missing_ok=True)
        # 不用展开嵌套归档即可从 APK 取出 OpenJDK 许可和公开分发说明。
        (ASSETS / 'OPENJDK-GPLv2-CLASSPATH-LICENSE.txt').write_bytes(notices['legal/java.base/LICENSE'])
        (ASSETS / 'RUNTIME-NOTICE.txt').write_bytes((HERE / 'notices/运行时来源.txt').read_text(encoding='utf-8').encode('utf-8'))
        print(f'{PACKAGE}: {parcel.stat().st_size} bytes, SHA-256 {file_digest(parcel)}')
        print(f'{INDEX}: {len(hashes)} files, {package_size} expanded bytes, SHA-256 {digest(index)}; {len(imports)} ELF')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('official_tar_xz', type=Path, help='官方资产文件；来源和固定摘要见 runtime.lock.json')
    args = parser.parse_args()
    prepare(args.official_tar_xz)
