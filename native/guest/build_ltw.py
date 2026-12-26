#!/usr/bin/env python3
"""从经 Git 根树验证的 LTW 源独立编译 arm64；仅生成研究产物，不调用 Gradle、不写 assets/jniLibs。"""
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
    cli.add_argument('--archive', required=True, type=Path, help='锁定官方 LTW 源码 tar.gz')
    cli.add_argument('--ndk', required=True, type=Path, help='Android NDK 25.2.9519653 根目录')
    cli.add_argument('--jobs', type=int, choices=range(1, 17), default=4, metavar='1..16', help='本地编译并行度')
    cli.add_argument('--repeat', action='store_true', help='使用另一个全新的构建目录，便于比较两个产物')
    args = cli.parse_args()
    ltw = LOCK['sourceLeads']['ltw']
    work = HERE / ('.w-ltw-repeat' if args.repeat else '.w-ltw')
    try:
        require(not work.exists(), f'请保留或移走已有输出，不复用构建缓存：{work}')
        ndk = args.ndk.resolve(strict=True)
        revision = (ndk/'source.properties').read_text(encoding='utf-8').splitlines()
        require('Pkg.Revision = ' + ltw['ndk'] in revision, 'NDK 版本不符')
        require(' ' not in str(work) and ' ' not in str(ndk), 'ndk-build 的项目路径、NDK 路径不能包含空格')
        wrapper = 'ltw/src/main/tinywrapper/'
        files = snapshot(args.archive, 'LTW-'+ltw['commit'], ltw['tree'], lambda p: p.startswith(wrapper) or p == 'LICENSE')
        work.mkdir()
        for name, data in files.items():
            if name == 'LICENSE':
                (work / 'LICENSE').write_bytes(data)
                continue
            # 检出的上游目录中另有一个不参与 Android.mk 的主机 glsl_compiler 工具。不复制或执行。
            if data[:4] == b'\x7fELF' or data.startswith((b'MZ', b'!<arch>')):
                continue
            if name == wrapper+'license_notice.c':
                # 唯一的本地源码差异：NDK r25 的 clang 仍把本机时钟写进此版权字符串。
                # 保留全部版权归属和 LGPL 字样；只把不稳定的时间替换为明确标注的固定源修订。
                marker = b'"Build date: "__DATE__" "__TIME__'
                require(data.count(marker) == 1, '固定修订的构建时间标记不存在')
                data = data.replace(marker, b'"Source revision: '+ltw['commit'].encode('ascii')+b'"')
            dest = work / 'src' / name[len(wrapper):]
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)
        env = dict(os.environ, NDK_ROOT=str(ndk), SOURCE_DATE_EPOCH='1747252460')
        env.pop('PYTHONHOME', None)
        env.pop('PYTHONPATH', None)
        if os.name == 'nt':
            # 与 NDK 本身 build/ndk-build.cmd 相同的入口，无 shell 字符串拼接。
            command = [str(ndk/'prebuilt/windows-x86_64/bin/make.exe'), '-O', '-f',
                       (ndk/'build/core/build-local.mk').as_posix(), 'SHELL=cmd']
        else:
            command = [str(ndk/'ndk-build')]
        subprocess.run(command + [f'-j{args.jobs}', 'NDK_PROJECT_PATH=null',
                       'APP_BUILD_SCRIPT=src/Android.mk', 'NDK_APPLICATION_MK=src/Application.mk',
                       'NDK_OUT=obj', 'NDK_LIBS_OUT=lib', 'APP_ABI=arm64-v8a', 'APP_PLATFORM=android-21',
                       'APP_SHORT_COMMANDS=true', 'NDK_DEBUG=0', 'APP_LDFLAGS=-Wl,-z,max-page-size=16384', 'ltw'],
                       env=env, cwd=work, check=True)
        # 未剥离的调试对象保留原始 GNU build-id；研究产物去掉依赖调试路径的标识，改用最终字节 SHA-256。
        unstripped = work/'obj/local/arm64-v8a/libltw.so'
        require(unstripped.is_file(), 'NDK 未输出 libltw.so')
        product = work/'lib/arm64-v8a/libltw.so'
        strip_name = 'llvm-strip.exe' if os.name == 'nt' else 'llvm-strip'
        strips = list((ndk/'toolchains/llvm/prebuilt').glob('*/bin/'+strip_name))
        require(len(strips) == 1, '无法唯一定位 NDK llvm-strip')
        product.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run([str(strips[0]), '--strip-unneeded', '--remove-section=.note.gnu.build-id', '-o', str(product), str(unstripped)], check=True)
        data = product.read_bytes()
        needed, sonames, loads = inspect_elf(data)
        require(sonames == ['libltw.so'] and 'libEGL.so' in needed and min(loads) >= 16384, 'LTW 动态库或段对齐不符')
        require(b'For use under LGPL-3.0.' in data, '编译后 LTW 版权声明丢失')
        print(f'{product}\nSHA-256={hashlib.sha256(data).hexdigest()}  字节={len(data)}')
        print('arm64-v8a / '+' '.join(needed)+' / PT_LOAD='+str(loads)+'；未打包、未做 GPU 联测。')
        return 0
    except (OSError, ValueError, EOFError, tarfile.TarError, subprocess.CalledProcessError) as e:
        print(f'独立构建失败：{e}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
