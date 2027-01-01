"""Verify the packaged launch boundary and obtain a factual inventory. Run with python tools/check_delivery.py <apk> <aapt>."""
from pathlib import Path
import hashlib
import io
import json
import re
import subprocess
import struct
import sys
import zipfile


def elf_details(data):
    if data[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<HH', data, 16) != (3, 183):
        raise ValueError('Not an Android-compatible AArch64 shared ELF')
    phoff, shoff = struct.unpack_from('<QQ', data, 32)
    phsize, nph, shsize, nsh = struct.unpack_from('<HHHH', data, 54)
    align = [seg[7] for seg in (struct.unpack_from('<IIQQQQQQ', data, phoff + i * phsize) for i in range(nph)) if seg[0] == 1]
    sh = [struct.unpack_from('<IIQQQQIIQQ', data, shoff + i * shsize) for i in range(nsh)]
    exports = set()
    for syms in (s for s in sh if s[1] == 11):
        strings = sh[syms[6]]
        table = data[strings[4]:strings[4]+strings[5]]
        for off, info, vis, index, _, _ in struct.iter_unpack('<IBBHQQ', data[syms[4]:syms[4]+syms[5]]):
            if index and info >> 4 in (1, 2) and (vis & 3) in (0, 3):
                exports.add(table[off:table.index(0, off)].decode('ascii'))
    return align, exports


BUNDLED_JAVA = {
    8: ('318825cd1b9095c5382acfca0e4cecd09e3a5cd17149323c54d50b8987d01fa8', 'lib/aarch64/jli/libjli.so', 'lib/aarch64/server/libjvm.so', {65536}),
    17: ('ab455cd282c14630b1fed0d561e7f0228f97e0cdbf32a2b7d3b921c9455eb8d3', 'lib/libjli.so', 'lib/server/libjvm.so', {4096}),
    21: ('8048100ad4976e3f43d1439d6156758c0213f974fd859a630990e0a2dbe660a3', 'lib/libjli.so', 'lib/server/libjvm.so', {4096}),
    25: ('45bfc035d5ce4520d01e4ff7a23260be34e24033acac42ba79fbd3fc5627f4da', 'lib/libjli.so', 'lib/server/libjvm.so', {4096}),
}


def check_runtime(z):
    if any(n.startswith('assets/runtime/pojav17') for n in z.namelist()):
        raise ValueError('Legacy runtime parcel still packaged')
    result = {}
    for major, (pinned, jli, jvm, page) in BUNDLED_JAVA.items():
        index = z.read(f'assets/runtime/jre{major}-arm64.index')
        if hashlib.sha256(index).hexdigest() != pinned:
            raise ValueError(f'Java {major} manifest is not the audited manifest')
        raw = z.read(f'assets/runtime/jre{major}-arm64.zip')
        if len(raw) > 96*1024*1024:
            raise ValueError(f'Oversized Java {major} parcel')
        lines = index.decode('ascii').splitlines()
        with zipfile.ZipFile(io.BytesIO(raw)) as jre:
            if len(jre.namelist()) != len(lines) or len(set(jre.namelist())) != len(lines):
                raise ValueError(f'Wrong Java {major} member set')
            for line in lines:
                expected, size, name = line.split('\t')
                if jre.getinfo(name).file_size != int(size):
                    raise ValueError('Wrong size: '+name)
                with jre.open(name) as f:
                    if hashlib.file_digest(f, 'sha256').hexdigest() != expected:
                        raise ValueError('Changed runtime member: '+name)
            for path, symbol in [(jli, 'JLI_Launch'), (jvm, 'JNI_CreateJavaVM')]:
                align, exports = elf_details(jre.read(path))
                if not align or set(align) != page or symbol not in exports:
                    raise ValueError(f'Wrong guest ABI or symbol: Java {major} {path}')
        result[major] = {'files': len(lines), 'zip_bytes': len(raw), 'page_bytes': min(page)}
    return result


def inspect(apk, aapt):
    def run(*args):
        return subprocess.check_output([str(aapt), *args], encoding='utf-8', errors='replace')
    badging = run('dump', 'badging', str(apk))
    manifest = run('dump', 'xmltree', str(apk), 'AndroidManifest.xml')
    if "package: name='dev.zpcl.nextlab'" not in badging or "versionCode='40'" not in badging or "versionName='0.19.21-lab'" not in badging or ':game' not in manifest or 'GameJvmService' not in manifest:
        raise ValueError('Wrong app or no private embedded game component')
    if 'android.permission.INTERNET' not in manifest:
        raise ValueError('Missing Internet permission for the online catalog')
    if re.search(r'E: queries\b', manifest) or 'getLaunchIntentForPackage' in manifest:
        raise ValueError('Unexpected external launcher visibility')
    service = manifest.split('E: service', 1)[-1].split('E: ', 1)[0]
    if not re.search(r'android:exported[^\n]*(?:0x0\b|false)', service):
        raise ValueError('Game service must not be exported')
    game = [b for b in manifest.split('E: activity')[1:] if 'GameActivity' in b.split('E: ', 1)[0]]
    if len(game) != 1:
        raise ValueError('Missing GameActivity')
    head = game[0].split('E: ', 1)[0]
    if ':game' not in head or not re.search(r'android:exported[^\n]*(?:0x0\b|false)', head):
        raise ValueError('GameActivity must run in :game and not be exported')
    with zipfile.ZipFile(apk) as z:
        entries = z.namelist()
        if len(entries) != len(set(entries)):
            raise ValueError('Duplicate APK entries')
        arm64 = [s for s in entries if s.startswith('lib/arm64-v8a/') and s.endswith('.so')]
        if not arm64 or any(s.startswith('lib/') and s.endswith('.so') and s not in arm64 for s in entries):
            raise ValueError('Wrong packaged ABI')
        bridge = 'lib/arm64-v8a/libpojavexec_headless.so'
        expected = {'Java_com_oracle_dalvik_VMLauncher_launchJVM', 'Java_dev_zpcl_nextlab_EmbeddedJvm_verifyLaunchLibraries',
                    'Java_net_kdt_pojavlaunch_utils_JREUtils_chdir','Java_net_kdt_pojavlaunch_utils_JREUtils_dlopen',
                    'Java_dev_zpcl_nextlab_EmbeddedJvm_dlopenGlobal', 'Java_dev_zpcl_nextlab_EmbeddedJvm_updateLinkerPath',
                    'Java_dev_zpcl_nextlab_EmbeddedJvm_installExitTrap'}
        if bridge not in arm64 or len(arm64) < 2:
            raise ValueError('Missing JLI or graphics bridge')
        # 内置 Java 25 的 libjli/libjvm 全部 NEEDED libc++_shared.so，运行时包不带，必须随 APK 提供。
        # 0.19.19 起游戏 JVM 的 exit 陷阱依赖 bytehook（MIT，1.1.x 为 16 KB 对齐）。
        if 'lib/arm64-v8a/libbytehook.so' not in arm64 or 'assets/licenses/ByteHook-MIT.txt' not in entries:
            raise ValueError('Missing bytehook or its license')
        if 'lib/arm64-v8a/libc++_shared.so' not in arm64:
            raise ValueError('Missing libc++_shared.so required by bundled Java 25')
        lock = json.loads((Path(__file__).resolve().parent.parent / 'native/guest/guest.lock.json').read_text(encoding='utf-8'))['pojav']
        table = lock['nativeTable']
        guest = {}
        for lib, (_, sha, size) in table.items():
            name = 'lib/arm64-v8a/' + lib
            if name not in arm64:
                raise ValueError('Missing locked guest library: '+lib)
            data = z.read(name)
            if len(data) != size or hashlib.sha256(data).hexdigest() != sha:
                raise ValueError('Changed guest library: '+lib)
            guest[lib] = min(elf_details(data)[0])
        jar = z.read('assets/lwjgl3/lwjgl-glfw-classes.jar')
        if len(jar) != lock['alignedJar']['size'] or hashlib.sha256(jar).hexdigest() != lock['alignedJar']['sha256']:
            raise ValueError('Changed Pojav LWJGL classes')
        renderers = json.loads((Path(__file__).resolve().parent.parent / 'native/renderers/renderers.lock.json').read_text(encoding='utf-8'))['renderers']
        renderer_align = {}
        for lib, meta in renderers.items():
            name = 'lib/arm64-v8a/' + lib
            if name not in arm64:
                raise ValueError('Missing locked renderer: '+lib)
            data = z.read(name)
            if len(data) != meta['size'] or hashlib.sha256(data).hexdigest() != meta['sha256']:
                raise ValueError('Changed renderer: '+lib)
            if 'assets/' + meta['licenseFile'].split('assets/', 1)[-1] not in entries:
                raise ValueError('Missing renderer license: '+lib)
            renderer_align[lib] = min(elf_details(data)[0])
        graphics = False
        for name in arm64:
            if name.rsplit('/', 1)[-1] in table or name.rsplit('/', 1)[-1] in renderers:
                continue  # 锁定的 Pojav 预编译件，按 sha 核验；对齐如实报告，不在此处改写。
            align, symbols = elf_details(z.read(name))
            if not align or min(align) < 16384:
                raise ValueError('Unaligned application shim: '+name)
            if name == bridge and not expected <= symbols:
                raise ValueError('Missing launch JNI: '+str(expected-symbols))
            if {'pojavSwapBuffers', 'pojavCreateContext', 'pojavInit'} <= symbols:
                graphics = True
        if not graphics:
            raise ValueError('Missing Pojav window ABI exports')
        runtime = check_runtime(z)
        dex = b''.join(z.read(n) for n in entries if re.fullmatch(r'classes(?:[0-9]+)?\.dex', n))
        for required in (b'Ldev/zpcl/nextlab/MainActivity;', b'Ldev/zpcl/nextlab/EngineActivity;', b'Ldev/zpcl/nextlab/GameJvmService;',
                         b'Ldev/zpcl/nextlab/EmbeddedJvm;', b'Ldev/zpcl/nextlab/PclTitleBarKt;', b'Ldev/zpcl/nextlab/PclLaunchPanelKt;',
                         b'Ldev/zpcl/nextlab/ZpclControlsKt;', b'Ldev/zpcl/nextlab/pcltheme/PclThemeKt;',
                         b'Ldev/zpcl/nextlab/DeskUiKt;', b'Ldev/zpcl/nextlab/PclDownloadLinkPagesKt;',
                         b'Ldev/zpcl/nextlab/PclSettingOtherPagesKt;', b'Ldev/zpcl/nextlab/PclIcons;',
                         b'Ldev/zpcl/nextlab/OnlineCatalog;', b'https://api.modrinth.com/v2',
                         b'https://mod.mcimirror.top/curseforge/v1', b'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json',
                         b'M789.504 912.896h-195.072', b'PclDlShader', b'PclNavDownload', b'PclSearch',
                         b'Ldev/zpcl/nextlab/PclDownloadControlsKt;', b'Ldev/zpcl/nextlab/PclResourceItemKt;',
                         b'PclLoadingPickaxe', b'M 963.6 858.2 410.816 305.504', b'M0,0L2,0L1,4',
                         b'Ldev/zpcl/nextlab/PclVanillaInstallPageKt;', b'Ldev/zpcl/nextlab/PclResourceDetailPageKt;',
                         b'Ldev/zpcl/nextlab/VanillaLoaderCatalog;', b'Ldev/zpcl/nextlab/CatalogDependencyResolver;',
                         b'maven.neoforged.net', b'dependency_type', b'relationType',
                         b'PclSetupControl', b'PclSetupGamepad', b'PclSetupJava', b'PclSetupControlManage',
                         b'PclTitleLogo', b'Ldev/zpcl/nextlab/PclUiScale;', b'Ldev/zpcl/nextlab/pcltheme/PclPageEnter;',
                         b'Ldev/zpcl/nextlab/McModCatalog;', b'bmclapi2.bangbang93.com',
                         b'Ldev/zpcl/nextlab/GameInstaller;', b'Ldev/zpcl/nextlab/ForgeInstaller;', b'Ldev/zpcl/nextlab/JvmTask;',
                         b'Ldev/zpcl/nextlab/InstallSession;', b'dev.zpcl.nextlab.internal.TASK', b'Ldev/zpcl/nextlab/BundledJava;', b'Ldev/zpcl/nextlab/PclDownloadManagerKt;',
                         b'Ldev/zpcl/nextlab/GameActivity;', b'Ldev/zpcl/nextlab/GameLaunch;', b'Ldev/zpcl/nextlab/JavaRuntimes;',
                         b'Ldev/zpcl/nextlab/PclSetupJavaPageKt;', b'Lorg/tukaani/xz/XZInputStream;', b'-Dorg.lwjgl.opengl.libname=',
                         b'Ldev/zpcl/nextlab/LaunchSettings;', b'Ldev/zpcl/nextlab/Renderer;', b'Ldev/zpcl/nextlab/PclSetupLaunchPageKt;',
                         b'POJAVEXEC_EGL', b'MG_DIR_PATH', b'ALSOFT_CONF', b'libmobileglues.so',
                         b'Ldev/zpcl/nextlab/ServersDat;', b'Ldev/zpcl/nextlab/VersionSettings;', b'Ldev/zpcl/nextlab/PclVersionPagesKt;',
                         b'Ldev/zpcl/nextlab/PclVersionSelectKt;', b'libng_gl4es.so', b'libMobileGL.so', b'MOBILEGL_DISABLE_TIMERQUERY',
                         b'Landroidx/activity/compose/ComponentActivityKt;', b'Landroidx/compose/ui/platform/ComposeView;'):
            if required not in dex:
                raise ValueError('Missing compiled class: '+repr(required))
        if any(s in dex for s in (b'getLaunchIntentForPackage', b'Ldev/zpcl/probe/Check;', b'Lcom/zalith/', b'Lcom/tungsten/fcl/', b'zuanxu53-hub', b'MovTery')):
            raise ValueError('Unexpected external launcher path or guest code in ART/Dex')
        if any(s in dex for s in (b'Ldev/zpcl/nextlab/PclUi;', b'Ldev/zpcl/nextlab/TitleSymbol;', b'Ldev/zpcl/nextlab/HomePanel;')):
            raise ValueError('The previous self-drawn View implementation is still packaged')
        with zipfile.ZipFile(io.BytesIO(z.read('assets/engine/next-probe.jar'))) as j:
            c = j.read('dev/zpcl/probe/Check.class')
            q = j.read('dev/zpcl/probe/Processor.class')
            if q[:4] != b'\xca\xfe\xba\xbe' or int.from_bytes(q[6:8], 'big') != 52:
                raise ValueError('Missing Java 8 SE processor bytecode')
            if c[:4] != b'\xca\xfe\xba\xbe' or int.from_bytes(c[6:8], 'big') != 52:
                raise ValueError('Missing Java 8 SE guest bytecode')
        licenses = [s for s in entries if 'license' in s.lower() or 'notice' in s.lower()]
        if not any('lgpl' in s.lower() for s in licenses) or not any('classpath' in s.lower() for s in licenses):
            raise ValueError('Pojav/OpenJDK notices missing')
        if any(re.search(r'(?:zalith|com[/.]tungsten[/.]fcl)', s, re.I) for s in entries):
            raise ValueError('Unexpected third-party launcher path')
        return dict(file=apk.name, bytes=apk.stat().st_size, sha256=hashlib.sha256(apk.read_bytes()).hexdigest(),
                    native_arm64=sorted(arm64), guest_page_align=guest, renderer_page_align=renderer_align, runtime=runtime, jli_jni=sorted(expected),
                    guest_assets={s:z.getinfo(s).file_size for s in entries if s.startswith(('assets/guest/','assets/engine/'))},
                    notice_count=len(licenses), debuggable='application-debuggable' in badging)


if __name__ == '__main__':
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    print(json.dumps(inspect(Path(sys.argv[1]), Path(sys.argv[2])), ensure_ascii=True, indent=2))
