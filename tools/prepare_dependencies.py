"""Run python tools/prepare_dependencies.py before the first Gradle build (Python 3.10+)."""
import hashlib
import json
import shutil
import sys
import tempfile
from pathlib import Path
from urllib.request import urlopen
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
STAR = ROOT / 'native/starling'
JAVA = ROOT / 'native/runtime'


def matches(path, expected):
    if not path.is_file():
        return False
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest() == expected


def fetch(url, path, expected):
    if matches(path, expected):
        return
    if path.exists():
        raise ValueError(f'Checksum mismatch in {path}. Move it aside before retrying.')
    path.parent.mkdir(parents=True, exist_ok=True)
    print('Downloading', url, flush=True)
    with tempfile.TemporaryDirectory(dir=path.parent) as tmp:
        part = Path(tmp) / 'download'
        with urlopen(url, timeout=120) as response, part.open('wb') as out:
            shutil.copyfileobj(response, out)
        if not matches(part, expected):
            raise ValueError(f'Checksum mismatch for {url}')
        part.replace(path)


def main():
    lock = json.loads((STAR / 'starling.lock.json').read_text(encoding='utf8'))
    missing = {name: sha for name, sha in lock['files'].items()
               if not matches(STAR / name, sha)}
    if missing:
        apk = ROOT / '.local-tmp/starling.apk'
        fetch(lock['url'], apk, lock['sha256'])
        with ZipFile(apk) as archive:
            for name, sha in missing.items():
                target = (STAR / name).resolve()
                if not target.is_relative_to(STAR) or target.exists():
                    raise ValueError(f'Check existing file or invalid path: {target}')
                data = archive.read(name)
                if hashlib.sha256(data).hexdigest() != sha:
                    raise ValueError(name)
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)

    sys.path.insert(0, str(JAVA))
    import prepare_bundled
    runtimes = json.loads((JAVA / 'bundled.lock.json').read_text(encoding='utf8'))
    for version, spec in runtimes['runtimes'].items():
        fetch(spec['asset_url'], JAVA / 'vendor' / spec['asset_name'], spec['asset_sha256'])
        expected = spec['derived']['index_sha256']
        prepare_bundled.build(version, spec)
        if spec['derived']['index_sha256'] != expected:
            raise ValueError(f'JRE {version} index mismatch')


if __name__ == '__main__':
    main()
