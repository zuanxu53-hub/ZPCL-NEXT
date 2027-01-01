#!/usr/bin/env python3
"""为 Android arm64 构建 libshaderc.so 与 libspirv-cross.so（Minecraft 26.3 的 lwjgl-shaderc / lwjgl-spvc 3.4.3 使用）。

26.3 的 OpenGL 后端（com.mojang.renderpearl）先用 shaderc 把 GLSL 编成 SPIR-V，再用 SPIRV-Cross 转回 GLSL，
两者缺一就在 Initializing game 阶段崩溃。

版本与 Mojang 的 natives-linux 一致（取自 jar 里的 *.so.git）：
  shaderc      2c8cae778eec0283b44acbe7ed1a386865d78799
  SPIRV-Cross  6c09849fe88c48eaed08413aa022aaa136a3a057
shaderc 的 glslang / SPIRV-Tools / SPIRV-Headers 按该提交的 DEPS 取，放进 shaderc/third_party/。

产物名与 LWJGL 一致：shaderc_shared → libshaderc.so，spirv-cross-c-shared → libspirv-cross.so。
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


def die(msg):
    print('错误：' + msg, file=sys.stderr)
    sys.exit(1)


def run(cmd, **kw):
    print('>', ' '.join(str(c) for c in cmd), flush=True)
    r = subprocess.run([str(c) for c in cmd], encoding='utf-8', errors='replace', **kw)
    if r.returncode != 0:
        die(f'命令失败（{r.returncode}）')


def new_work(name):
    # 不删除旧目录：每次用新的工作目录。
    n = 0
    while (HERE / f'.w/{name}-{n}').exists():
        n += 1
    work = HERE / f'.w/{name}-{n}'
    work.mkdir(parents=True)
    return work


def main():
    cli = argparse.ArgumentParser()
    cli.add_argument('--shaderc', required=True, type=Path, help='shaderc 源码（third_party 下已放好 glslang/spirv-tools/spirv-headers）')
    cli.add_argument('--spirv-cross', required=True, type=Path)
    cli.add_argument('--ndk', required=True, type=Path, help='NDK 27.3.13750724')
    cli.add_argument('--cmake', required=True, type=Path, help='Android SDK 的 cmake/3.22.1 目录')
    cli.add_argument('--out', type=Path, default=HERE / 'libs/spirv')
    cli.add_argument('--jobs', type=int, default=os.cpu_count() or 4)
    cli.add_argument('--verify-shaderc', type=Path, help='LWJGL 3.4.1 SPV symbol manifest (requires llvm-readelf and llvm-nm)')
    a = cli.parse_args()

    shaderc = a.shaderc.resolve(strict=True)
    cross = a.spirv_cross.resolve(strict=True)
    for d in ('glslang', 'spirv-tools', 'spirv-headers'):
        if not (shaderc / 'third_party' / d / 'CMakeLists.txt').is_file():
            die(f'shaderc/third_party/{d} 缺失')
    ndk = a.ndk.resolve(strict=True)
    cmake_bin = a.cmake.resolve(strict=True) / 'bin'
    exe = '.exe' if os.name == 'nt' else ''
    cmake, ninja = cmake_bin / f'cmake{exe}', cmake_bin / f'ninja{exe}'
    host = next((ndk / 'toolchains/llvm/prebuilt').iterdir())
    strip = host / f'bin/llvm-strip{exe}'

    def configure(src, work, name, extra):
        prefix = f'-ffile-prefix-map={src.as_posix()}={name} -ffile-prefix-map={work.as_posix()}=build'
        run([cmake, '-S', src, '-B', work, '-G', 'Ninja', f'-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}',
             f'-DCMAKE_TOOLCHAIN_FILE={(ndk / "build/cmake/android.toolchain.cmake").as_posix()}',
             '-DANDROID_ABI=arm64-v8a', f'-DANDROID_PLATFORM=android-{API}', '-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON',
             '-DANDROID_STL=c++_static', '-DCMAKE_BUILD_TYPE=Release',
             f'-DPython3_EXECUTABLE={Path(sys.executable).as_posix()}',
             f'-DCMAKE_C_FLAGS={prefix}', f'-DCMAKE_CXX_FLAGS={prefix}',
             '-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,--build-id=none',
             *extra])

    results = []

    # shaderc: retain SPIRV-Tools C API looked up by LWJGL 3.4.1 SPV$Functions.
    symbols_file = HERE / "lwjgl341-spv-symbols.txt"
    required_symbols = [line.strip() for line in symbols_file.read_text(encoding="utf-8").splitlines() if line.strip()]
    if len(required_symbols) != 55 or len(set(required_symbols)) != 55:
        die("LWJGL SPV symbol manifest must contain 55 unique names")
    work = new_work("shaderc")
    undefined = " ".join(f"-Wl,--undefined={name}" for name in required_symbols)
    configure(shaderc, work, "shaderc", [
        "-DSHADERC_SKIP_TESTS=ON", "-DSHADERC_SKIP_EXAMPLES=ON", "-DSHADERC_SKIP_COPYRIGHT_CHECK=ON",
        "-DSPIRV_SKIP_EXECUTABLES=ON", "-DSPIRV_SKIP_TESTS=ON",
        "-DSPIRV_TOOLS_BUILD_STATIC=ON", "-DSPIRV_WERROR=OFF",
        "-DENABLE_GLSLANG_BINARIES=OFF", "-DGLSLANG_TESTS=OFF", "-DBUILD_SHARED_LIBS=OFF",
        f"-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,--build-id=none {undefined}",
    ])
    run([cmake, "--build", work, "-j", str(a.jobs), "--target", "shaderc_shared"])
    so = next(work.rglob("libshaderc_shared.so"), None) or die("没有产出 libshaderc_shared.so")
    results.append((so, "libshaderc.so"))
    # SPIRV-Cross：只建 C API 共享库（GLSL / HLSL / MSL / reflect 后端都在里面）。
    # Apply the MobileGlues workaround to a private copy, never the upstream checkout.
    staged = new_work('cross-src')
    shutil.copytree(cross, staged, dirs_exist_ok=True, ignore=shutil.ignore_patterns('.git'))
    run([sys.executable, HERE / 'apply_mg.py', staged])
    cross = staged
    work = new_work('spirv-cross')
    configure(cross, work, 'SPIRV-Cross', [
        '-DSPIRV_CROSS_SHARED=ON', '-DSPIRV_CROSS_STATIC=OFF', '-DSPIRV_CROSS_CLI=OFF',
        '-DSPIRV_CROSS_ENABLE_TESTS=OFF', '-DSPIRV_CROSS_SKIP_INSTALL=ON'])
    run([cmake, '--build', work, '-j', str(a.jobs), '--target', 'spirv-cross-c-shared'])
    so = next(work.rglob('libspirv-cross-c-shared.so'), None) or die('没有产出 libspirv-cross-c-shared.so')
    results.append((so, 'libspirv-cross.so'))

    a.out.mkdir(parents=True, exist_ok=True)
    for so, name in results:
        dest = a.out / name
        shutil.copyfile(so, dest)
        run([strip, '--strip-unneeded', dest])
        if not dest.is_file() or dest.stat().st_size == 0:
            die(f'{name} strip 后未生成有效文件')
        data = dest.read_bytes()
        digest = hashlib.sha256(data).hexdigest()
        print(f'{name}  {len(data)}  sha256={digest}')
        if name == 'libshaderc.so' and a.verify_shaderc:
            verify = HERE / 'verify_shaderc_symbols.py'
            nm = host / f'bin/llvm-nm{exe}'
            readelf = host / f'bin/llvm-readelf{exe}'
            run([sys.executable, verify, '--library', dest, '--readelf', readelf,
                 '--nm', nm, '--symbols', a.verify_shaderc.resolve(strict=True)])


if __name__ == '__main__':
    main()
