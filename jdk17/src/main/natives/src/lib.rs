#![allow(unsafe_op_in_unsafe_fn)]
mod jvm;
mod vm_structs;

use jni_sys::{JNIEnv, jclass, jlong};
use std::ffi::CStr;
use std::sync::OnceLock;

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_seraphina_methodswap_hotspot_JVM_methodChangeFlag(_: *mut JNIEnv, _: jclass) -> jlong {
    static FLAG: OnceLock<usize> = OnceLock::new();
    *FLAG.get_or_init(|| locate_flag().unwrap_or(0)) as jlong
}

unsafe fn locate_flag() -> Option<usize> {
    let field = |name| vm_structs::field(b"JVMFlag\0", name);
    let table = field(b"flags\0")?;
    let count = field(b"numFlags\0")?;
    let name = field(b"_name\0")?;
    let address = field(b"_addr\0")?;
    let size = vm_structs::type_size(b"JVMFlag\0")?;
    if !table.is_static || !count.is_static || table.address == 0 || count.address == 0
        || name.offset + 8 > size || address.offset + 8 > size {
        return None;
    }
    let base = *(table.address as *const usize);
    let length = *(count.address as *const usize);
    if base == 0 || length > 65536 { return None; }
    for index in 0..length {
        let entry = base + index * size;
        let key = *((entry + name.offset) as *const *const i8);
        if !key.is_null() && CStr::from_ptr(key).to_bytes() == b"AllowRedefinitionToAddDeleteMethods" {
            return Some(*((entry + address.offset) as *const usize));
        }
    }
    None
}
