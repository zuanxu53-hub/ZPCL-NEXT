#!/usr/bin/env python3
"""用官方源码为 Android arm64 构建 LWJGL 3.4.3 的原生库（26.3 起的 SDL 版本用）。

产物：liblwjgl.so（核心 + 静态 libffi 3.8.0）、liblwjgl_opengl.so、liblwjgl_stb.so、libfreetype.so（FreeType 2.14.3）。
SDL3 另见 build_sdl3.py；OpenAL 沿用随包的 libopenal.so。

输入必须是解压后的官方源码树：
  --lwjgl     LWJGL/lwjgl3 tag 3.4.3，且已用**默认（全部）binding** 运行 `ant compile-templates generate`。
              org_lwjgl_system_JNI.c 只含已启用 binding 用到的调用签名；关掉 binding 会少导出几百个
              JNI 跳板，而 Mojang 的 lwjgl-3.4.3.jar 是全量生成的，运行时会 UnsatisfiedLinkError。
              下方 main() 会核对：JNI.c 的导出数必须是 1775。
  --libffi    libffi v3.8.0 发布包（LWJGL 3.4.3 的 ffi.h 即对应 3.8.0）
  --freetype  FreeType 2.14.3 发布包（Mojang 的 lwjgl-freetype 3.4.3-mojang-2.15.0 使用 LWJGL-CI/freetype VER-2-14-3）
构建方式参考 LWJGL 的 config/linux/build.xml，但编译器换成 NDK clang，链接时 16 KiB 段对齐。
"""
import argparse
import concurrent.futures as cf
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys

API = 26
HERE = Path(__file__).resolve().parent

# JDK 25 的 jni.h 需要平台的 jni_md.h；Android arm64 是 LP64，与 Linux 相同。
JNI_MD = """#ifndef _JAVASOFT_JNI_MD_H_
#define _JAVASOFT_JNI_MD_H_
#define JNIEXPORT __attribute__((visibility("default")))
#define JNIIMPORT __attribute__((visibility("default")))
#define JNICALL
typedef int jint;
typedef long jlong;
typedef signed char jbyte;
#endif
"""

# libffi 3.8.0 aarch64 / Android：不用静态蹦床（避免按文件重映射本库），闭包走 dlmalloc 的匿名映射。
FFICONFIG = """#define HAVE_ALLOCA_H 1
#define HAVE_AS_CFI_PSEUDO_OP 1
#define HAVE_HIDDEN_VISIBILITY_ATTRIBUTE 1
#define HAVE_INTTYPES_H 1
#define HAVE_MEMCPY 1
#define HAVE_MMAP 1
#define HAVE_MMAP_ANON 1
#define HAVE_MMAP_FILE 1
#define HAVE_STDINT_H 1
#define HAVE_STDLIB_H 1
#define HAVE_STRING_H 1
#define HAVE_SYS_MMAN_H 1
#define HAVE_UNISTD_H 1
#define STDC_HEADERS 1
#define SIZEOF_DOUBLE 8
#define SIZEOF_LONG_DOUBLE 16
#define SIZEOF_SIZE_T 8
#define SYMBOL_UNDERSCORE 0
#define EH_FRAME_FLAGS "a"
#define LT_OBJDIR ".libs/"
#ifdef HAVE_HIDDEN_VISIBILITY_ATTRIBUTE
#ifdef LIBFFI_ASM
#define FFI_HIDDEN(name) .hidden name
#else
#define FFI_HIDDEN __attribute__ ((visibility ("hidden")))
#endif
#else
#ifdef LIBFFI_ASM
#define FFI_HIDDEN(name)
#else
#define FFI_HIDDEN
#endif
#endif
"""

# Android 26 上缺的、LWJGL 核心会引用的函数：aligned_alloc 自 API 28 才有。
COMPAT = """#pragma once
#ifndef __ASSEMBLER__
#include <stdlib.h>
#include <malloc.h>
#if __ANDROID_API__ < 28
static inline void *lwjgl_android_aligned_alloc(size_t a, size_t s) { return memalign(a, s); }
#define aligned_alloc lwjgl_android_aligned_alloc
#endif
#endif
"""


def die(msg):
    raise SystemExit('LWJGL 3.4.3 原生库构建失败：' + msg)


def find_tools(ndk: Path):
    # 直接调用 clang 可执行文件并传 --target：Windows 上的 .cmd 包装受 8191 字符命令行限制，链接 opengl 的 194 个目标文件会超长。
    exe = '.exe' if os.name == 'nt' else ''
    bins = list((ndk / 'toolchains/llvm/prebuilt').glob('*/bin'))
    if len(bins) != 1:
        die('无法唯一定位 NDK 工具链')
    b = bins[0]
    t = f'--target=aarch64-linux-android{API}'
    return [b / ('clang' + exe), t], [b / ('clang++' + exe), t], b / ('llvm-ar' + exe), b / ('llvm-strip' + exe)


def run(cmd, cwd=None):
    r = subprocess.run([str(c) for c in cmd], cwd=cwd, capture_output=True, text=True, encoding='utf-8', errors='replace')
    if r.returncode != 0:
        sys.stderr.write(' '.join(map(str, cmd))[:600] + '\n' + r.stdout[-4000:] + r.stderr[-6000:])
        die(f'命令失败（{r.returncode}）')
    return r


def compile_all(cc, sources, flags, objdir: Path, jobs):
    objdir.mkdir(parents=True, exist_ok=True)
    objs = []
    seen = set()

    def one(src: Path):
        stem = src.stem
        n = 0
        name = stem
        while name in seen:
            n += 1
            name = f'{stem}_{n}'
        seen.add(name)
        obj = objdir / (name + '.o')
        objs.append(obj)
        return src, obj

    pairs = [one(s) for s in sources]
    with cf.ThreadPoolExecutor(jobs) as ex:
        list(ex.map(lambda p: run([*cc, '-c', *flags, p[0], '-o', p[1]]), pairs))
    return objs


def link(cc, objs, out: Path, extra, version_script=None):
    cmd = [*cc, '-shared', '-fPIC', '-O3', '-Wl,-z,noexecstack', '-Wl,-z,max-page-size=16384',
           '-Wl,--no-undefined', '-Wl,--build-id=none', f'-Wl,-soname,{out.name}', '-o', out, *objs, *extra]
    if version_script:
        cmd.insert(len(cc) + 1, f'-Wl,--version-script,{version_script}')
    run(cmd)


def gl_sources(gl: Path, stage: Path):
    """Match each JNI dispatch to the slot read by Minecraft's GLCapabilities."""
    generated = gl / 'generated'
    java = (generated / 'java/org/lwjgl/opengl/GLCapabilities.java').read_text(encoding='utf-8')
    slots = dict(re.findall(r'(\w+) = caps\.get\((\d+)\);', java))
    # Canonical name=slot lines from Mojang lwjgl-opengl-3.4.3.jar (sorted by name).
    layout = ''.join(f'{name}={slots[name]}\n' for name in sorted(slots))
    if hashlib.sha256(layout.encode()).hexdigest() != '42f10cd629e776f880aaebf7edccdfc5e1b3aebc0456147110916049e108c95a':
        die('GLCapabilities 与 Minecraft 3.4.3 的函数表不匹配')
    stage.mkdir(parents=True, exist_ok=True)
    sources = []
    calls = changed = 0
    pattern = re.compile(r'(\b(\w+) = \(\w+\)tlsGetFunction\()(\d+)\)')

    def align(match):
        nonlocal changed
        slot = slots[match[2]]
        changed += slot != match[3]
        return match[1] + slot + ')'

    for src in sorted((generated / 'c').glob('*.c')):
        if src.name == 'org_lwjgl_opengl_WGL.c':
            continue
        text = src.read_text(encoding='utf-8')
        aligned, count = pattern.subn(align, text)
        if count != text.count('tlsGetFunction('):
            die(f'Unrecognized OpenGL dispatch in {src.name}')
        calls += count
        target = stage / src.name
        target.write_bytes(aligned.encode())
        sources.append(target)
    if calls != 2270:
        die(f'Expected 2270 OpenGL JNI calls, found {calls}')
    print(f'OpenGL JNI: {calls} checked, {changed} slots corrected')
    return sources


def main():
    cli = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    cli.add_argument('--lwjgl', required=True, type=Path)
    cli.add_argument('--libffi', required=True, type=Path)
    cli.add_argument('--freetype', required=True, type=Path)
    cli.add_argument('--jdk', required=True, type=Path, help='JDK 25（只取 include/jni.h）')
    cli.add_argument('--ndk', required=True, type=Path, help='NDK 27.3.13750724')
    cli.add_argument('--out', type=Path, default=HERE / 'libs/lwjgl343')
    cli.add_argument('--jobs', type=int, default=os.cpu_count() or 4)
    a = cli.parse_args()

    lw = a.lwjgl.resolve(strict=True) / 'modules/lwjgl'
    if not (lw / 'core/src/generated/c/org_lwjgl_system_JNI.c').is_file():
        die('LWJGL 源码树里没有生成的 C 文件，请先运行 ant compile-templates generate')
    n_jni = (lw / 'core/src/generated/c/org_lwjgl_system_JNI.c').read_text(encoding='utf-8').count('JNIEXPORT')
    if n_jni != 1775:
        die(f'org_lwjgl_system_JNI.c 有 {n_jni} 个导出，应为 1775：生成时关掉了部分 binding，请用默认 binding 重新 generate')
    ffi = a.libffi.resolve(strict=True)
    ft = a.freetype.resolve(strict=True)
    if "PACKAGE_VERSION='3.8.0'" not in (ffi / 'configure').read_text(encoding='utf-8', errors='replace'):
        die('libffi 源码不是 3.8.0')
    if 'FFI_VERSION_STRING "3.8.0"' not in (lw / 'core/src/main/c/libffi/ffi.h').read_text():
        die('LWJGL 的 ffi.h 不是 3.8.0')
    cc, cxx, ar, strip = find_tools(a.ndk.resolve(strict=True))
    work = HERE / '.w'
    gen = work / 'include'
    gen.mkdir(parents=True, exist_ok=True)
    (gen / 'jni_md.h').write_text(JNI_MD)
    (gen / 'fficonfig.h').write_text(FFICONFIG)
    (gen / 'android_compat.h').write_text(COMPAT)
    a.out.mkdir(parents=True, exist_ok=True)
    jdkinc = a.jdk.resolve(strict=True) / 'include'

    base = ['-O3', '-fPIC', '-DNDEBUG', '-DLWJGL_LINUX', '-DLWJGL_arm64', '-D_GNU_SOURCE',
            '-U_FORTIFY_SOURCE', '-D_FORTIFY_SOURCE=0', '-fno-strict-aliasing', '-w',
            f'-I{gen}', f'-I{jdkinc}', f'-include{gen / "android_compat.h"}']
    lwc = ['-std=gnu11', *base, f'-I{lw / "core/src/main/c"}', f'-I{lw / "core/src/main/c/linux"}']
    vs = a.lwjgl.resolve() / 'config/linux/version.script'

    # ---- libffi（静态，使用 LWJGL 自带的 ffi.h / ffitarget.h，保证 ABI 与 JNI 代码一致）----
    ffiinc = [f'-I{lw / "core/src/main/c/libffi"}', f'-I{lw / "core/src/main/c/libffi/aarch64"}',
              f'-I{ffi / "include"}', f'-I{ffi / "src/aarch64"}']
    ffisrc = [ffi / 'src' / n for n in ('prep_cif.c', 'types.c', 'raw_api.c', 'java_raw_api.c', 'closures.c', 'tramp.c')]
    ffisrc += [ffi / 'src/aarch64/ffi.c', ffi / 'src/aarch64/sysv.S']
    ffiobjs = compile_all(cc, ffisrc, ['-std=gnu11', *base, '-DHAVE_CONFIG_H', *ffiinc], work / 'ffi', a.jobs)
    libffi = work / 'libffi.a'
    libffi.unlink(missing_ok=True)
    run([ar, 'rcs', libffi, *ffiobjs])

    # ---- liblwjgl.so ----
    core = lw / 'core/src'
    # liburing 的 compat.h 是 LWJGL 为 glibc 手写的；bionic 已在 <linux/time_types.h> 定义 __kernel_timespec。
    # 只在工作目录的副本上改这一处，官方源码树保持原样。
    import shutil
    uring = work / 'liburing'
    if uring.exists():
        shutil.rmtree(uring)
    shutil.copytree(core / 'main/c/linux/liburing', uring)
    compat = uring / 'include/liburing/compat.h'
    text = compat.read_text()
    old = 'struct __kernel_timespec {\n\tint64_t\t\ttv_sec;\n\tlong long\ttv_nsec;\n};\n'
    if old not in text:
        die('liburing/compat.h 与预期不符')
    compat.write_text(text.replace(old, '#include <linux/time_types.h> /* Android：bionic 自带 */\n'))
    uinc = [f'-I{uring}', f'-I{uring / "include"}']
    srcs = sorted((core / 'main/c').glob('*.c')) + sorted((core / 'generated/c').glob('*.c')) + \
        sorted((core / 'generated/c/linux').glob('*.c'))
    objs = compile_all(cc, sorted(uring.glob('*.c')), [*lwc, *uinc], work / 'uring', a.jobs)
    objs += compile_all(cc, srcs, [*lwc, *uinc, *ffiinc], work / 'core', a.jobs)
    link(cc, objs, a.out / 'liblwjgl.so', [libffi, '-ldl', '-llog'], vs)

    # ---- liblwjgl_opengl.so ----
    gl = lw / 'opengl/src'
    glsrc = gl_sources(gl, work / 'gl-aligned')
    objs = compile_all(cc, glsrc, [*lwc, f'-I{gl / "main/c"}'], work / 'opengl', a.jobs)
    link(cc, objs, a.out / 'liblwjgl_opengl.so', ['-ldl'], vs)

    # ---- liblwjgl_stb.so ----
    st = lw / 'stb/src'
    objs = compile_all(cc, sorted((st / 'generated/c').glob('*.c')), [*lwc, f'-isystem{st / "main/c"}'], work / 'stb', a.jobs)
    link(cc, objs, a.out / 'liblwjgl_stb.so', ['-lm'], vs)

    # ---- libfreetype.so（FreeType 自身，LWJGL 通过 dlsym 动态调用，不含 JNI）----
    ftmods = ['base/ftsystem.c', 'base/ftinit.c', 'base/ftdebug.c', 'base/ftbase.c', 'base/ftbbox.c', 'base/ftbdf.c',
              'base/ftbitmap.c', 'base/ftcid.c', 'base/ftfstype.c', 'base/ftgasp.c', 'base/ftglyph.c', 'base/ftgxval.c',
              'base/ftmm.c', 'base/ftotval.c', 'base/ftpatent.c', 'base/ftpfr.c', 'base/ftstroke.c', 'base/ftsynth.c',
              'base/fttype1.c', 'base/ftwinfnt.c', 'autofit/autofit.c', 'bdf/bdf.c', 'cff/cff.c', 'cid/type1cid.c',
              'gzip/ftgzip.c', 'lzw/ftlzw.c', 'pcf/pcf.c', 'pfr/pfr.c', 'psaux/psaux.c', 'pshinter/pshinter.c',
              'psnames/psnames.c', 'raster/raster.c', 'sdf/sdf.c', 'sfnt/sfnt.c', 'smooth/smooth.c', 'svg/svg.c',
              'truetype/truetype.c', 'type1/type1.c', 'type42/type42.c', 'winfonts/winfnt.c', 'cache/ftcache.c']
    ftsrc = [ft / 'src' / m for m in ftmods if (ft / 'src' / m).is_file()]
    ftflags = ['-std=gnu11', '-O2', '-fPIC', '-DNDEBUG', '-DFT2_BUILD_LIBRARY', '-DFT_CONFIG_OPTION_SYSTEM_ZLIB',
               '-fvisibility=hidden', '-w', f'-I{ft / "include"}']
    objs = compile_all(cc, ftsrc, ftflags, work / 'freetype', a.jobs)
    link(cc, objs, a.out / 'libfreetype.so', ['-lz', '-lm'])

    for so in sorted(a.out.glob('*.so')):
        run([strip, '--strip-unneeded', so])
        d = so.read_bytes()
        print(f'{so.name}  {len(d)}  sha256={hashlib.sha256(d).hexdigest()}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
