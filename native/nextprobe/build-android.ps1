# 仅使用已有 Cargo、Android 目标标准库和 NDK；常规 Gradle 构建不依赖此步骤。
param(
    [Parameter(Mandatory = $true)][string]$Ndk,
    [ValidateSet('arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86')][string]$Abi = 'arm64-v8a'
)
$ErrorActionPreference = 'Stop'
$targets = @{
    'arm64-v8a' = @('aarch64-linux-android', 'aarch64-linux-android26');
    'armeabi-v7a' = @('armv7-linux-androideabi', 'armv7a-linux-androideabi26');
    'x86_64' = @('x86_64-linux-android', 'x86_64-linux-android26');
    'x86' = @('i686-linux-android', 'i686-linux-android26')
}
$triple, $clangTarget = $targets[$Abi]
$clang = Join-Path $Ndk 'toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe'
if (-not (Test-Path -LiteralPath $clang -PathType Leaf)) { throw "找不到 NDK clang：$clang" }
$cargo = (Get-Command cargo -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$target = Join-Path $PSScriptRoot 'target'
$manifest = Join-Path $PSScriptRoot 'Cargo.toml'
& $cargo build --offline --release --target $triple --target-dir $target --manifest-path $manifest
if ($LASTEXITCODE -ne 0) { throw "Rust 构建失败；请确认本机已有 $triple 目标。" }
$stage = Join-Path $target "$triple/release"
$so = Join-Path $stage 'libnextprobe.so'
& $clang "--target=$clangTarget" -std=c11 -O2 -fPIC -fvisibility=hidden -shared -Wall -Wextra -Werror `
    (Join-Path $PSScriptRoot 'jni_bridge.c') (Join-Path $stage 'libnextprobe_core.a') `
    '-Wl,--no-undefined,--exclude-libs,ALL,-soname,libnextprobe.so,-z,max-page-size=16384' `
    -lunwind -ldl -lm -llog -o $so
if ($LASTEXITCODE -ne 0) { throw 'JNI 动态库链接失败，未改动应用输出。' }
$dest = Join-Path $PSScriptRoot "../../app/src/main/jniLibs/$Abi"
[void][System.IO.Directory]::CreateDirectory($dest)
Copy-Item -LiteralPath $so -Destination $dest
Get-Item -LiteralPath (Join-Path $dest 'libnextprobe.so')
