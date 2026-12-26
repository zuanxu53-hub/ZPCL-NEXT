#!/usr/bin/env python3
"""用官方发布源码为 Android arm64 构建 libSDL3.so（Minecraft 26.3 的 lwjgl-sdl 3.4.3 使用）。

输入：SDL3-3.4.14 官方发布包解压目录（REVISION.txt 必须是 release-3.4.14-0-g147a8ee32，
与 Mojang natives-linux 里 libSDL3 的构建标记一致）。
构建：SDL 自带的 CMake + NDK 工具链，API 26，16 KiB 段对齐。
关闭：HIDAPI（USB/蓝牙手柄直连，需要整套 HIDDeviceManager Java 实现）、Camera、测试、示例、SDL3.jar。
其余子系统保持 SDL 默认，与官方桌面构建的 API 面一致（SDL 的 dynapi 始终导出全部 API）。

Java 侧（org.libsdl.app.*）不用 SDL 的 Java 源码，由 app 自己实现 JNI 契约。
"""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys

API = 26
HERE = Path(__file__).resolve().parent
REVISION = 'release-3.4.14-0-g147a8ee32'


def die(msg):
    print('错误：' + msg, file=sys.stderr)
    sys.exit(1)


def run(cmd, **kw):
    print('>', ' '.join(str(c) for c in cmd), flush=True)
    r = subprocess.run([str(c) for c in cmd], encoding='utf-8', errors='replace', **kw)
    if r.returncode != 0:
        die(f'命令失败（{r.returncode}）')


def main():
    cli = argparse.ArgumentParser()
    cli.add_argument('--sdl', required=True, type=Path)
    cli.add_argument('--ndk', required=True, type=Path, help='NDK 27.3.13750724')
    cli.add_argument('--cmake', required=True, type=Path, help='Android SDK 的 cmake/3.22.1 目录')
    cli.add_argument('--out', type=Path, default=HERE / 'libs/sdl3')
    cli.add_argument('--jobs', type=int, default=os.cpu_count() or 4)
    a = cli.parse_args()

    src = a.sdl.resolve(strict=True)
    rev = (src / 'REVISION.txt').read_text(encoding='utf-8').strip()
    if rev != REVISION:
        die(f'SDL 源码版本是 {rev}，需要 {REVISION}')
    ndk = a.ndk.resolve(strict=True)
    cmake_bin = a.cmake.resolve(strict=True) / 'bin'
    exe = '.exe' if os.name == 'nt' else ''
    cmake, ninja = cmake_bin / f'cmake{exe}', cmake_bin / f'ninja{exe}'
    host = next((ndk / 'toolchains/llvm/prebuilt').iterdir())
    strip = host / f'bin/llvm-strip{exe}'

    # 不删除旧目录：每次用一个新的工作目录（路径已由 -ffile-prefix-map 映射掉，不影响复现）。
    n = 0
    while (HERE / f'.w/sdl3-{n}').exists():
        n += 1
    work = HERE / f'.w/sdl3-{n}'
    work.mkdir(parents=True)
    # 去掉 __FILE__ 里的本机绝对路径，保证可复现。
    prefix = f'-ffile-prefix-map={src.as_posix()}=SDL3 -ffile-prefix-map={work.as_posix()}=build'
    run([cmake, '-S', src, '-B', work, '-G', 'Ninja', f'-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}',
         f'-DCMAKE_TOOLCHAIN_FILE={(ndk / "build/cmake/android.toolchain.cmake").as_posix()}',
         '-DANDROID_ABI=arm64-v8a', f'-DANDROID_PLATFORM=android-{API}', '-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON',
         '-DCMAKE_BUILD_TYPE=Release',
         f'-DCMAKE_C_FLAGS={prefix}', f'-DCMAKE_CXX_FLAGS={prefix}',
         '-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,--build-id=none',
         '-DSDL_SHARED=ON', '-DSDL_STATIC=OFF', '-DSDL_TEST_LIBRARY=OFF', '-DSDL_TESTS=OFF', '-DSDL_EXAMPLES=OFF',
         '-DSDL_INSTALL=OFF', '-DSDL_ANDROID_JAR=OFF', '-DSDL_HIDAPI=OFF', '-DSDL_CAMERA=OFF'])
    run([cmake, '--build', work, '-j', str(a.jobs)])

    so = work / 'libSDL3.so'
    if not so.is_file():
        die('没有产出 libSDL3.so')
    a.out.mkdir(parents=True, exist_ok=True)
    dest = a.out / 'libSDL3.so'
    shutil.copyfile(so, dest)
    run([strip, '--strip-unneeded', dest])
    data = dest.read_bytes()
    print(f'{dest.name}  {len(data)}  sha256={hashlib.sha256(data).hexdigest()}')


if __name__ == '__main__':
    main()
