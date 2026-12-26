#![deny(unsafe_op_in_unsafe_fn)]

use std::{slice, str};

const RELEASE_LIMIT: usize = 65_536;
const TOKEN_LIMIT: usize = 80;

fn token(value: &str) -> bool {
    (1..=TOKEN_LIMIT).contains(&value.len())
        && value.bytes().all(|b| {
            b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'+' | b'-')
        })
}

/// 按 Kotlin ReleaseReader 的规则读取两个字段；不访问文件，也不执行输入。
pub fn inspect_release(data: &[u8]) -> Option<(&str, &str)> {
    if data.is_empty() || data.len() > RELEASE_LIMIT || data.contains(&0) {
        return None;
    }
    let text = str::from_utf8(data).ok()?;
    let (mut version, mut arch) = (None, None);
    // Kotlin lineSequence 同时接受 LF、CRLF 和单独的 CR；多出的空行无影响。
    for line in text.split(['\r', '\n']) {
        let line = line.trim_matches([' ', '\t']);
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let Some((key, value)) = line.split_once('=') else { continue };
        let field = match key.trim_matches([' ', '\t']) {
            "JAVA_VERSION" => &mut version,
            "OS_ARCH" => &mut arch,
            _ => continue,
        };
        let value = value.trim_matches([' ', '\t']);
        let value = value.strip_prefix('"').and_then(|v| v.strip_suffix('"')).unwrap_or(value);
        if field.is_some() || !token(value) {
            return None;
        }
        *field = Some(value);
    }
    Some((version?, arch?))
}

/// 成功时写入 `version\narch\0` 并返回不含 NUL 的长度；失败返回 0，不写输出。
///
/// # Safety
/// 非空输入指针须对应 `len` 个可读字节，非空输出指针须至少有 `capacity` 个可写字节；
/// 两个缓冲区不可重叠，且在本次调用期间均须有效。
#[no_mangle]
pub unsafe extern "C" fn nextprobe_inspect_release(
    data: *const u8,
    len: usize,
    out: *mut u8,
    capacity: usize,
) -> usize {
    if data.is_null() || out.is_null() || len == 0 || len > RELEASE_LIMIT {
        return 0;
    }
    // JNI 已检查长度，并在本次调用期间独占输入快照。
    let data = unsafe { slice::from_raw_parts(data, len) };
    let Some((version, arch)) = inspect_release(data) else { return 0 };
    let n = version.len() + 1 + arch.len();
    if capacity <= n {
        return 0;
    }
    // 仅借用实际使用的空间；每个字段最多 80 个 ASCII 字节。
    let dst = unsafe { slice::from_raw_parts_mut(out, n + 1) };
    dst[..version.len()].copy_from_slice(version.as_bytes());
    dst[version.len()] = b'\n';
    dst[version.len() + 1..n].copy_from_slice(arch.as_bytes());
    dst[n] = 0;
    n
}

#[cfg(test)]
mod tests;
