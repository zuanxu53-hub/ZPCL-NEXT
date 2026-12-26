#!/usr/bin/env python3
"""Verify the shaderc exports required by LWJGL 3.4.1 SPV$Functions and 16 KiB ELF loads."""
import argparse
import re
import subprocess
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--library', required=True, type=Path)
    parser.add_argument('--readelf', required=True, type=Path)
    parser.add_argument('--nm', required=True, type=Path)
    parser.add_argument('--symbols', required=True, type=Path)
    args = parser.parse_args()
    required = [line.strip() for line in args.symbols.read_text(encoding='utf-8').splitlines() if line.strip()]
    output = subprocess.check_output([str(args.nm), '-D', '--defined-only', str(args.library)], text=True)
    exports = {m.group(1) for line in output.splitlines() if (m := re.search(r'\s([A-Za-z_][A-Za-z0-9_]*)$', line))}
    missing = sorted(set(required) - exports)
    if missing:
        raise SystemExit(f"shaderc missing LWJGL SPV exports ({len(required)-len(missing)}/{len(required)}): {', '.join(missing)}")
    headers = subprocess.check_output([str(args.readelf), '-h', str(args.library)], text=True)
    if 'AArch64' not in headers:
        raise SystemExit('shaderc is not AArch64')
    program = subprocess.check_output([str(args.readelf), '-l', str(args.library)], text=True)
    loads = [line for line in program.splitlines() if re.search(r'\bLOAD\b', line)]
    if not loads or any(not re.search(r'0x4000\s*$', line) for line in loads):
        raise SystemExit('shaderc PT_LOAD segments are not all aligned to 16 KiB')
    print(f'verified {len(required)}/{len(required)} LWJGL SPV symbols; all {len(loads)} PT_LOAD alignments are 0x4000')


if __name__ == '__main__':
    main()
