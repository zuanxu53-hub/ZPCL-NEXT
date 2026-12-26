#!/usr/bin/env python3
"""固定提交的游戏侧来源核验。仅用 Python 3.9+ 标准库，不解包、不执行 JAR/SO、不写 APK。"""
import argparse
import hashlib
import io
import json
from pathlib import Path
import struct
import sys
import tarfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
LOCK = json.loads((HERE / 'guest.lock.json').read_text(encoding='utf-8'))
MIB = 1024 * 1024


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git_id(kind, data):
    return hashlib.sha1(kind + b' ' + str(len(data)).encode('ascii') + b'\0' + data).digest()


def tree_id(entries):
    # Git 排序时目录名等效于带 '/' 后缀；tar 的目录权限、时间、压缩器均不参与对象哈希。
    root = {}
    for path, mode, oid in entries:
        parent = root
        parts = path.split('/')
        for part in parts[:-1]:
            parent = parent.setdefault(part, {})
            require(isinstance(parent, dict), '树对象中出现文件/目录冲突')
        require(parts[-1] not in parent, '归档重复路径：' + path)
        parent[parts[-1]] = (mode, oid)

    def compute(node):
        chunks = []
        for name, value in node.items():
            name = name.encode('utf-8')
            if isinstance(value, dict):
                mode, child, sort_as = b'40000', compute(value), name + b'/'
            else:
                mode, child = value
                sort_as = name
            chunks.append((sort_as, mode + b' ' + name + b'\0' + child))
        return git_id(b'tree', b''.join(x[1] for x in sorted(chunks)))

    return compute(root).hex()


def snapshot(file, prefix, expected_tree, wanted):
    """重建完整 Git 树，但仅保留调用者选中的字节；不在文件系统展开归档。"""
    entries, kept, total = [], {}, 0
    with tarfile.open(file, mode='r|gz') as tar:
        for item in tar:
            if item.name == prefix and item.isdir():
                continue
            require(item.name.startswith(prefix + '/'), '不是固定修订的官方归档目录')
            path = item.name[len(prefix) + 1:]
            require(all(p not in ('', '.', '..') for p in path.split('/')) and '\\' not in path,
                    '无效归档路径：' + path)
            if item.isdir():
                continue
            total += item.size
            require(total <= 768 * MIB and len(entries) < 30000 and item.size <= 112 * MIB,
                    '源码快照超出审计上限')
            if item.issym():
                data, mode = item.linkname.encode('utf-8'), b'120000'
            else:
                require(item.isfile(), '不支持的源码成员：' + path)
                data = tar.extractfile(item).read()
                require(len(data) == item.size, '截断：' + path)
                mode = b'100755' if item.mode & 0o111 else b'100644'
            entries.append((path, mode, git_id(b'blob', data)))
            if wanted(path):
                require(item.isfile(), '不允许链接做核验输入：' + path)
                kept[path] = data
    actual = tree_id(entries)
    require(actual == expected_tree, f'官方根树不符：实际 {actual}，预期 {expected_tree}')
    print(f'Git 根树通过：{actual}，{len(entries)} 个文件对象')
    return kept


def inspect_elf(data):
    require(data[:7] == b'\x7fELF\x02\x01\x01' and len(data) >= 64, '非小端 ELF64')
    h = struct.unpack_from('<16sHHIQQQIHHHHHH', data)
    require(h[1:3] == (3, 183) and h[8:10] == (64, 56) and h[11] == 64, '非 AArch64 ET_DYN')
    require(h[5] + h[9]*h[10] <= len(data) and h[6] + h[11]*h[12] <= len(data), 'ELF 表越界')
    ph = [struct.unpack_from('<IIQQQQQQ', data, h[5]+56*i) for i in range(h[10])]
    sections = [struct.unpack_from('<IIQQQQIIQQ', data, h[6]+64*i) for i in range(h[12])]
    dynamic = [s for s in sections if s[1] == 6]
    loads = [s[-1] for s in ph if s[0] == 1]
    require(loads and len(dynamic) == 1 and all(s[0] != 3 for s in ph), '非预期共享库类型')
    dyn = dynamic[0]
    require(dyn[6] < len(sections) and dyn[9] == 16 and dyn[5] % 16 == 0, '动态表无效')
    strings = sections[dyn[6]]
    require(strings[1] == 3 and dyn[4]+dyn[5] <= len(data) and strings[4]+strings[5] <= len(data), '动态字符串表越界')
    text = data[strings[4]:strings[4]+strings[5]]
    needed, sonames = [], []
    for i in range(dyn[4], dyn[4]+dyn[5], 16):
        tag, offset = struct.unpack_from('<qQ', data, i)
        if tag == 0:
            break
        if tag in (1, 14):
            end = text.find(b'\0', offset)
            require(end >= offset, '动态字符串缺失')
            (needed if tag == 1 else sonames).append(text[offset:end].decode('ascii'))
    return needed, sonames, loads


def verify_mojang(raw):
    m = LOCK['mojang']
    require(len(raw) == m['size'] and hashlib.sha1(raw).hexdigest() == m['sha1'] and
            hashlib.sha256(raw).hexdigest() == m['sha256'], 'Mojang 版本 JSON 与锁不符，不解释其内容')
    d = json.loads(raw)
    require(d['id'] == '1.20.1' and d['javaVersion']['majorVersion'] == 17 and
            d['mainClass'] == 'net.minecraft.client.main.Main', '原版基本要求变化')
    names = [lib['name'].split(':') for lib in d['libraries'] if lib['name'].startswith('org.lwjgl:')]
    require(all(x[2] == m['lwjgl'] for x in names) and sorted(x[1] for x in names if len(x) == 3) == m['javaModules'],
            'LWJGL 模块或版本不符')
    require(sorted({x[3] for x in names if len(x) == 4}) == m['desktopClassifiers'], '平台分类器不符')
    print('Mojang 1.20.1：Java 17 / LWJGL 3.3.1 / 七个 Java 模块；没有 Android 原生分类器')


def verify_pojav(archive):
    p, jar, native = LOCK['pojav'], LOCK['pojav']['jar'], LOCK['pojav']['nativeTable']
    prefix, jarpath = p['arm64Dir'], jar['path']
    hashes = dict(p['sourceBlobs'])
    hashes.update({'jre_lwjgl3glfw/libs/' + n: v for n, v in p['glfwBuildInputs'].items()})
    version = jarpath.rsplit('/', 1)[0] + '/version'
    hashes.update({jarpath: jar['blob'], version: jar['versionBlob']})
    hashes.update({prefix+n: row[0] for n, row in native.items()})
    data = snapshot(archive, 'PojavLauncher-' + p['commit'], p['tree'], hashes.__contains__)
    for name, oid in hashes.items():
        require(name in data and git_id(b'blob', data[name]).hex() == oid, '缺失或不同的 blob：' + name)
    require(data[version].decode('ascii') == jar['componentVersion'], '资源版本标记不符')
    for filename in p['glfwBuildInputs']:
        with zipfile.ZipFile(io.BytesIO(data['jre_lwjgl3glfw/libs/'+filename])) as z:
            manifest = z.read('META-INF/MANIFEST.MF').decode('utf-8').splitlines()
            expected = ('Bundle-Version: 3.0.2' if filename == 'jsr305.jar' else
                        'Specification-Version: 3.2.3' if filename == 'lwjgl-jemalloc.jar' else
                        'Specification-Version: 3.3.3-snapshot')
            require(expected in manifest, '构建输入版本与实测记录不同：'+filename)
    print('输入 JAR：九个 LWJGL 3.3.3-snapshot，jemalloc 3.2.3，JSR305 3.0.2')
    b = data[jarpath]
    require(len(b) == jar['size'] and hashlib.sha256(b).hexdigest() == jar['sha256'], '胖 JAR 摘要不符')
    with zipfile.ZipFile(io.BytesIO(b)) as z:
        names = z.namelist()
        require({'org/lwjgl/glfw/GLFW.class', 'org/lwjgl/glfw/CallbackBridge.class', 'org/lwjgl/opengl/Display.class',
                 'org/lwjgl/Version.class', 'org/lwjgl/openal/ALC.class'}.issubset(names), '缺少记录中的游戏侧类')
        require(not any(n.endswith(('.so', '.dll', '.dylib')) or (n.startswith('net/minecraft/') and n.endswith('.class')) for n in names),
                '未预期的客户端类或共享库')
        require(b'libpojavexec.so' in z.read('org/lwjgl/glfw/GLFW.class'), 'GLFW 无自定义桥加载契约')
        stored = {n.rsplit('/', 1)[-1][:-5]: z.read(n).decode('ascii').strip() for n in names
                  if n.startswith('META-INF/linux/arm64/org/lwjgl/') and n.endswith('.so.sha1')}
        require(stored == jar['rawNativeSha1'], 'JAR 中的 arm64 原生库摘要与审计记录不同')
        print(f'胖 JAR：{sum(n.endswith(".class") for n in names)} 个类；含 LWJGLX；不含共享库或 Mojang 客户端类')
    mismatches = []
    for name, (_, sha256, size) in native.items():
        b = data[prefix+name]
        require(len(b) == size and hashlib.sha256(b).hexdigest() == sha256, '原生库摘要不符：' + name)
        needed, sonames, loads = inspect_elf(b)
        print(f'{name}: ELF64/AArch64；SONAME={",".join(sonames) or "无"}；NEEDED={",".join(needed)}；PT_LOAD 对齐={min(loads)}..{max(loads)}')
        if name in stored:
            actual = hashlib.sha1(b).hexdigest()
            if actual != stored[name]:
                mismatches.append(name)
                print(f'  字节不匹配：JAR {stored[name]} / ELF {actual}')
    audio = data[prefix+'libopenal.so']
    require(all(x in audio for x in (b'1.1 ALSOFT 1.20.1\0', b'112a0fc\0', b'fix64\0', b'libOpenSLES.so\0')), 'OpenAL 版本线索不符')
    require(len(mismatches) == 7 and set(stored)-set(native) == {'libglfw.so'}, '已记录的交叉核验结果变化，必须复核')
    print(f'{len(mismatches)} 个同时存在的原生文件与 JAR 内摘要不同。libglfw.so 只有 JAR 摘要，固定 arm64 目录无该文件。')


def main():
    cli = argparse.ArgumentParser(description=__doc__, epilog='退出码：0=所选证据通过；1=证据失败；2=参数不正确；3=要求可打包但条件未满足。')
    cli.add_argument('--pojav-tar', type=Path, metavar='PATH', help='官方固定源 tar.gz，验证整棵 Git 树及选定 JAR/ELF')
    source = cli.add_mutually_exclusive_group()
    source.add_argument('--mojang-json', type=Path, metavar='PATH', help='本地官方 1.20.1 元数据（不是客户端 JAR）')
    source.add_argument('--fetch-metadata', action='store_true', help='只联网读锁定的 Mojang 元数据；不下载游戏文件')
    cli.add_argument('--require-packageable', action='store_true', help='要求可打包；当前必须返回 3，不会暂存、打包或批准任何文件')
    args = cli.parse_args()
    if not any(vars(args).values()):
        cli.error('至少指定一种证据输入或 --require-packageable')
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(errors='backslashreplace')
    try:
        if args.mojang_json:
            with args.mojang_json.open('rb') as stream:
                verify_mojang(stream.read(128 * 1024))
        if args.fetch_metadata:
            url = LOCK['mojang']['metadata']
            with urllib.request.urlopen(url, timeout=30) as stream:
                require(stream.geturl() == url, '元数据地址发生重定向')
                verify_mojang(stream.read(128 * 1024))
        if args.pojav_tar:
            verify_pojav(args.pojav_tar)
        require(LOCK['packageAllowlist'] == [], '此程序不批准任何载荷，需重新审计')
        print('游戏侧打包：阻止。核验了来源不代表完成游戏启动。')
        return 3 if args.require_packageable else 0
    except (OSError, ValueError, KeyError, EOFError, struct.error, zipfile.BadZipFile, tarfile.TarError) as e:
        print(f'证据失败：{e}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
