#!/usr/bin/env python3
"""重建 Pojav 内嵌版本字符串指向的 OpenAL Soft 源；输出仅作 Android arm64 离线实验，不安装。"""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tarfile

from verify_guest import HERE, LOCK, inspect_elf, require, snapshot


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--archive', required=True, type=Path, help='锁定的 openal-soft 源码 tar.gz')
    cli.add_argument('--sdk', required=True, type=Path, help='含 NDK 25.2.9519653、CMake 3.22.1、Ninja 的 Android SDK')
    cli.add_argument('--repeat', action='store_true', help='在另一个全新的目录重建并比较')
    args = cli.parse_args()
    lock = LOCK['sourceLeads']['openal']
    work = HERE / ('.w-openal-repeat' if args.repeat else '.w-openal')
    try:
        require(not work.exists(), f'输出目录已存在，不复用缓存：{work}')
        sdk = args.sdk.resolve(strict=True)
        ext = '.exe' if os.name == 'nt' else ''
        ndk = sdk/'ndk/25.2.9519653'
        cmake = sdk/'cmake/3.22.1/bin'/('cmake'+ext)
        ninja = cmake.with_name('ninja'+ext)
        require('Pkg.Revision = 25.2.9519653' in (ndk/'source.properties').read_text().splitlines(), 'NDK 修订不符')
        require('Pkg.Revision = 3.22.1' in (cmake.parent.parent/'source.properties').read_text().splitlines() and
                subprocess.check_output([str(cmake), '--version']).splitlines()[0].split(b'-', 1)[0] == b'cmake version 3.22.1', 'CMake 修订不符')
        revision = lock['sourceCandidate'].rsplit('/', 1)[1]
        files = snapshot(args.archive, 'openal-soft-'+revision, lock['sourceTree'], lambda p: True)
        work.mkdir()
        src, out = work/'src', work/'out'
        for name, data in files.items():
            f = src/name
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_bytes(data)
        # 使用已验证源码，不捏造 Git 分支，也不嵌入未核发许可的可选 HRTF 数据集。
        subprocess.run([str(cmake), '-G', 'Ninja', '-S', 'src', '-B', 'out',
                        '-DCMAKE_MAKE_PROGRAM='+ninja.as_posix(),
                        '-DCMAKE_TOOLCHAIN_FILE='+(ndk/'build/cmake/android.toolchain.cmake').as_posix(),
                        '-DANDROID_ABI=arm64-v8a', '-DANDROID_PLATFORM=android-21', '-DANDROID_STL=c++_static',
                        '-DCMAKE_BUILD_TYPE=Release', '-DLIBTYPE=SHARED', '-DALSOFT_REQUIRE_OPENSL=ON',
                        '-DALSOFT_UTILS=OFF', '-DALSOFT_EXAMPLES=OFF', '-DALSOFT_UPDATE_BUILD_VERSION=OFF',
                        '-DALSOFT_EMBED_HRTF_DATA=OFF', '-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384'],
                       cwd=work, check=True)
        subprocess.run([str(cmake), '--build', 'out', '--target', 'OpenAL', '--parallel', '4'], cwd=work, check=True)
        product = work/'lib/arm64-v8a/libopenal.so'
        product.parent.mkdir(parents=True)
        strips = list((ndk/'toolchains/llvm/prebuilt').glob('*/bin/llvm-strip'+ext))
        require(len(strips) == 1, '无法唯一定位 NDK llvm-strip')
        # 保留 out 中的原始调试标识；最终可重验对象使用整文件 SHA-256 而非依赖构建路径的 GNU build-id。
        subprocess.run([str(strips[0]), '--strip-unneeded', '--remove-section=.note.gnu.build-id', '-o', str(product), str(out/'libopenal.so')], check=True)
        data = product.read_bytes()
        needed, sonames, loads = inspect_elf(data)
        require(sonames == ['libopenal.so'] and 'libOpenSLES.so' in needed and min(loads) >= 16384,
                '音频后端、库名或段对齐不符')
        print(f'{product}\nSHA-256={hashlib.sha256(data).hexdigest()}  字节={len(data)}')
        print('arm64-v8a / '+' '.join(needed)+' / PT_LOAD='+str(loads)+'；这是源码重建，不是历史 ELF；未打包、未真机播放。')
        return 0
    except (OSError, ValueError, EOFError, tarfile.TarError, subprocess.CalledProcessError) as e:
        print(f'独立音频构建失败：{e}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
