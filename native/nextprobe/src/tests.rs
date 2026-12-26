use super::*;
use std::ptr;

#[test]
fn accepts_jdk_metadata_without_normalizing_values() {
    let data = b"# note\r\nIGNORED=\"any value\"\r\n\tOS_ARCH\t= AMD64\rJAVA_VERSION = \"21.0.1+2-ea\"\t";
    assert_eq!(inspect_release(data), Some(("21.0.1+2-ea", "AMD64")));
    assert_eq!(inspect_release(b"JAVA_VERSION=8\nOS_ARCH=_"), Some(("8", "_")));
    assert_eq!(inspect_release("备注=你好\nJAVA_VERSION=17\nOS_ARCH=aarch64".as_bytes()), Some(("17", "aarch64")));
}

#[test]
fn requires_each_key_exactly_once() {
    for data in ["", "JAVA_VERSION=17", "OS_ARCH=x86", "java_version=17\nOS_ARCH=x86",
        "JAVA_VERSION=17\nOS_ARCH=x86\nJAVA_VERSION=17", "JAVA_VERSION=17\nOS_ARCH=x86\rOS_ARCH=x86"] {
        assert_eq!(inspect_release(data.as_bytes()), None, "{data:?}");
    }
}

#[test]
fn rejects_invalid_tokens_without_trimming_inside_quotes() {
    for value in ["", "\"\"", "\"", "\"17", "17\"", "\" 17\"", "'17'", "é", "17/ea", "a b", "17=1", "17 # note", "\u{a0}17"] {
        let data = format!("OS_ARCH=x86\nJAVA_VERSION={value}");
        assert_eq!(inspect_release(data.as_bytes()), None, "{value:?}");
    }
    assert_eq!(inspect_release(b"JAVA_VERSION=17\nOS_ARCH=x86/64"), None);
}

#[test]
fn validates_the_whole_input_before_reading_fields() {
    assert_eq!(inspect_release(b"JAVA_VERSION=17\nOS_ARCH=x86\n#\xff"), None);
    assert_eq!(inspect_release(b"JAVA_VERSION=17\nOS_ARCH=x86\n#\x00"), None);
    let mut data = b"JAVA_VERSION=17\nOS_ARCH=x86\n#".to_vec();
    data.resize(RELEASE_LIMIT, b'x');
    assert_eq!(inspect_release(&data), Some(("17", "x86")));
    data.push(b'x');
    assert_eq!(inspect_release(&data), None);
}

#[test]
fn token_and_wire_boundaries_are_exact() {
    let token = "a".repeat(80);
    let data = format!("JAVA_VERSION={token}\nOS_ARCH={token}");
    let mut out = [0xff; 162];
    let call = |buf: &mut [u8]| unsafe {
        nextprobe_inspect_release(data.as_ptr(), data.len(), buf.as_mut_ptr(), buf.len())
    };
    assert_eq!(call(&mut out[..161]), 0);
    assert_eq!(out, [0xff; 162]);
    assert_eq!(call(&mut out), 161);
    assert_eq!(&out[..161], format!("{token}\n{token}").as_bytes());
    assert_eq!(out[161], 0);
    assert_eq!(inspect_release(format!("{data}a").as_bytes()), None);
}

#[test]
fn ffi_rejects_nulls_and_preserves_output_on_invalid_data() {
    let data = b"BAD";
    let mut out = [0xcd; 4];
    unsafe {
        assert_eq!(nextprobe_inspect_release(ptr::null(), 1, out.as_mut_ptr(), 4), 0);
        assert_eq!(nextprobe_inspect_release(data.as_ptr(), 3, ptr::null_mut(), 0), 0);
        assert_eq!(nextprobe_inspect_release(data.as_ptr(), 3, out.as_mut_ptr(), 4), 0);
    }
    assert_eq!(out, [0xcd; 4]);
}
