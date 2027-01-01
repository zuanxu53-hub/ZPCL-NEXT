"""Verify ARM64 LWJGL dispatch in an APK against Java's GLCapabilities.

Pass --modern-jar lwjgl-opengl-3.4.3.jar to also check the SDL runtime.
Requires javap and NDK llvm-objdump. These inspect files without loading them.
"""
import argparse
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path


def java_slots(javap, jar, legacy):
    text = subprocess.check_output([javap, '-p', '-c', '-classpath', jar,
                                    'org.lwjgl.opengl.GLCapabilities'], text=True)
    if legacy and text.count('Method org/lwjgl/opengl/PojavRendererInit.onCreateCapabilities:') != 1:
        raise ValueError('Missing or repeated Android renderer initialization')
    pairs = re.findall(r'(?:[bs]ipush\s+|iconst_)(\d+)\s+\d+: invokevirtual .+?PointerBuffer.get:\(I\)J'
                       r'\s+\d+: putfield .+?Field (\w+):J', text)
    return {name: int(slot) for slot, name in pairs}


def dispatch_slot(code):
    # JNI env -> thread functions -> reserved3 -> pointer slot (8 bytes on ARM64).
    table = re.search(r'ldr\s+(x\d+), \[x\d+, #0x18\]', code)
    if table:
        load = re.search(r'ldr\s+x\d+, \[' + table[1] + r'(?:, #(0x[0-9a-f]+))?\]', code[table.end():])
        if load:
            return int(load[1] or '0', 16) // 8
    return None


def verify(args, jar, so, legacy):
    slots = java_slots(args.javap, jar, legacy)
    asm = subprocess.check_output([args.objdump, '--no-show-raw-insn', '-d', so], text=True)
    blocks = re.split(r'(?m)^[a-f0-9]+ <Java_org_lwjgl_opengl_(\w+)>:\n', asm)
    errors = []
    names = set()
    count = len(blocks) // 2
    for symbol, code in zip(blocks[1::2], blocks[2::2]):
        name = symbol.split('__')[0].split('_', 1)[1].replace('_1', '_').removeprefix('n')
        names.add(name)
        actual = dispatch_slot(code)
        if actual is None or slots.get(name) != actual:
            errors.append(f'{name}: Java={slots.get(name)} ARM64={actual}')
    print(f'{jar.name}: {count} JNI calls, {len(slots)} Java slots, {len(errors)} mismatches')
    if errors or names != slots.keys() or count != (2228 if legacy else 2270):
        raise ValueError('Unexpected OpenGL dispatch table. ' + ', '.join(errors[:8]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--modern-jar', type=Path)
    parser.add_argument('--objdump', default='llvm-objdump')
    parser.add_argument('--javap', default='javap')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(args.apk) as apk:
        jar = Path(tmp) / 'lwjgl-glfw-classes.jar'
        so = Path(tmp) / 'liblwjgl_opengl.so'
        jar.write_bytes(apk.read('assets/lwjgl3/lwjgl-glfw-classes.jar'))
        so.write_bytes(apk.read('lib/arm64-v8a/liblwjgl_opengl.so'))
        verify(args, jar, so, True)
        if args.modern_jar:
            so.write_bytes(apk.read('assets/lwjgl34/liblwjgl_opengl.so'))
            verify(args, args.modern_jar, so, False)


if __name__ == '__main__':
    main()
