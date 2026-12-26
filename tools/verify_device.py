"""Run the optional device acceptance test. With --install, update only the two lab packages; never clear user data."""
import argparse
from pathlib import Path
import re
import subprocess
import sys

PKG = 'dev.zpcl.nextlab'
RUNNER = PKG + '.test/dev.zpcl.nextlab.tests.EngineAcceptance'


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--adb', default='adb')
    p.add_argument('--serial', help='Select one authorized USB/wireless device')
    p.add_argument('--install', nargs=2, metavar=('LAB_DEBUG_APK', 'LAB_TEST_APK'), type=Path,
                   help='First install the matching Debug and instrumentation APKs. Existing data is retained.')
    a = p.parse_args()
    def run(*cmd, timeout=45):
        proc = subprocess.run([a.adb, *cmd], text=True, capture_output=True, encoding='utf-8', errors='replace', timeout=timeout)
        if proc.returncode: raise RuntimeError((proc.stderr or proc.stdout).strip())
        return proc.stdout.strip()
    devices = [line.split()[0] for line in run('devices').splitlines() if re.match(r'^\S+\s+device$', line.strip())]
    if a.serial and a.serial not in devices: raise RuntimeError('指定设备未连接或未授权。')
    if not a.serial and len(devices) != 1: raise RuntimeError('需要一台已授权的设备；如有多台，用 --serial 选择。')
    serial = a.serial or devices[0]
    def adb(*args, timeout=45): return run('-s', serial, *args, timeout=timeout)
    abi = adb('shell', 'getprop', 'ro.product.cpu.abilist64')
    page = adb('shell', 'getconf', 'PAGESIZE')
    if 'arm64-v8a' not in abi.split(',') or page != '4096':
        raise RuntimeError(f'此 Java 17 需要 ARM64 / 4096 字节页，设备报告 {abi or "unknown"} / {page}。')
    if a.install:
        for apk in a.install:
            if not apk.is_file(): raise RuntimeError('找不到 APK：' + str(apk))
        for apk in a.install:
            result = adb('install', '-r', '-t', str(apk.resolve()), timeout=150)
            if 'Success' not in result: raise RuntimeError(result)
    if RUNNER not in adb('shell', 'pm', 'list', 'instrumentation'):
        raise RuntimeError('未找到验收程序，请使用同次构建的 Debug APK 和测试 APK。')
    log = adb('shell', 'am', 'instrument', '-w', '-r', RUNNER, timeout=300)
    print(log)
    if not (re.search(r'^INSTRUMENTATION_CODE:\s*-1\s*$', log, re.M)
            and 'INSTRUMENTATION_RESULT: result=PASS:' in log
            and re.search(r'^INSTRUMENTATION_RESULT: runId=[0-9a-f]{32}\s*$', log, re.M)):
        raise RuntimeError('未获得匹配的内置 JVM 运行回执。本次不可记为通过。')
    print('已验证应用内 Java 自检；此项不验证 Minecraft 首帧或游戏输入。')


if __name__ == '__main__':
    try: main()
    except (OSError, RuntimeError, subprocess.TimeoutExpired) as exc:
        print(str(exc), file=sys.stderr); sys.exit(1)
