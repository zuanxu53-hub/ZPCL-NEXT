"""Build app/src/main/assets/lwjgl34/lwjgl-library-overlay.jar.

Contains only the patched org.lwjgl.system.Library.class. Runtime merges it over the
verified Minecraft LWJGL core artifact into an app-private copy, keeping it in the
original org.lwjgl automatic module (Forge JPMS rejects a second module with this package).
"""
import os
import pathlib
import shutil
import subprocess
import sys
import urllib.request
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[3]
HERE = pathlib.Path(__file__).resolve().parent
CACHE = ROOT / "scratch" / "lwjglboot"
OUT = ROOT / "app" / "src" / "main" / "assets" / "lwjgl34" / "lwjgl-library-overlay.jar"
DEPS = {
    "lwjgl-3.4.3.jar": "https://repo1.maven.org/maven2/org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar",
    "jspecify-1.0.0.jar": "https://repo1.maven.org/maven2/org/jspecify/jspecify/1.0.0/jspecify-1.0.0.jar",
}


def tool(name: str) -> str:
    home = os.environ.get("JAVA_HOME")
    if not home:
        sys.exit("JAVA_HOME is not set")
    exe = pathlib.Path(home) / "bin" / (name + (".exe" if os.name == "nt" else ""))
    if not exe.is_file():
        sys.exit(f"missing {exe}")
    return str(exe)


def main() -> None:
    CACHE.mkdir(parents=True, exist_ok=True)
    for name, url in DEPS.items():
        dst = CACHE / name
        if not dst.is_file():
            print("download", url)
            urllib.request.urlretrieve(url, dst)
    classes = HERE / "classes"
    shutil.rmtree(classes, ignore_errors=True)
    classes.mkdir()
    cp = os.pathsep.join(str(CACHE / n) for n in DEPS)
    subprocess.check_call([
        tool("javac"), "--release", "8", "-nowarn", "-encoding", "UTF-8",
        "-cp", cp, "-d", str(classes),
        str(HERE / "src" / "org" / "lwjgl" / "system" / "Library.java"),
    ])
    built = sorted(p.relative_to(classes).as_posix() for p in classes.rglob("*.class"))
    if built != ["org/lwjgl/system/Library.class"]:
        sys.exit(f"unexpected classes: {built}")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as z:
        name = built[0]
        info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        z.writestr(info, (classes / name).read_bytes())
    shutil.rmtree(classes, ignore_errors=True)
    print("wrote", OUT, OUT.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
