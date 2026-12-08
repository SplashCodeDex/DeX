//! JNI entry points for `com.dexstudios.dex.core.network.quic.NativeQuicBridge`.
//!
//! Shared identically between Desktop (`core/network`) and Android (`DeX/app`).
//! Server entry points (`nativeStartServer` / `nativeStopServer`) are compiled only
//! when the `server` feature is enabled (desktop targets); Android builds a lean
//! pure-client shared library with `--no-default-features`.

use bytes::Bytes;
use jni::JNIEnv;
#[cfg(feature = "server")]
use jni::objects::JObjectArray;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jint, jlong, jlongArray, jstring};

use crate::client;
#[cfg(feature = "server")]
use crate::server;

fn get_string(env: &mut JNIEnv, s: JString) -> Option<String> {
    env.get_string(&s).ok().map(Into::into)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativePing(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    JNI_TRUE
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeSetHostPin(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    sha256_hex: JString,
) -> jboolean {
    let Some(host) = get_string(&mut env, host) else {
        return JNI_FALSE;
    };
    let Some(sha256_hex) = get_string(&mut env, sha256_hex) else {
        return JNI_FALSE;
    };
    if client::set_host_pin(&host, &sha256_hex) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeGetHostPin(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) -> jstring {
    let Some(host) = get_string(&mut env, host) else {
        return std::ptr::null_mut();
    };
    let Some(pin) = client::get_host_pin(&host) else {
        return std::ptr::null_mut();
    };
    match env.new_string(pin) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeClearHostPin(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
) {
    if let Some(host) = get_string(&mut env, host) {
        client::clear_host_pin(&host);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeClearAllPins(
    _env: JNIEnv,
    _class: JClass,
) {
    client::clear_all_pins();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeGetLastError(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let Some(err) = client::last_error() else {
        return std::ptr::null_mut();
    };
    match env.new_string(err) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeOpenUpload(
    mut env: JNIEnv,
    _class: JClass,
    ip: JString,
    port: jint,
    path_and_query: JString,
    content_length: jlong,
) -> jlong {
    let Some(ip) = get_string(&mut env, ip) else {
        return 0;
    };
    let Some(path_and_query) = get_string(&mut env, path_and_query) else {
        return 0;
    };
    let Ok(port) = u16::try_from(port) else {
        return 0;
    };
    client::open_upload(&ip, port, &path_and_query, content_length) as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeWriteUploadChunk(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    data: JByteArray,
    len: jint,
) -> jboolean {
    if handle <= 0 || len < 0 {
        return JNI_FALSE;
    }
    let len = len as usize;
    let Ok(mut buf) = env.convert_byte_array(data) else {
        return JNI_FALSE;
    };
    if len > buf.len() {
        return JNI_FALSE;
    }
    buf.truncate(len);
    if client::write_upload_chunk(handle as u64, Bytes::from(buf)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeFinishUpload(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jint {
    if handle <= 0 {
        return -1;
    }
    client::finish_upload(handle as u64) as jint
}

/// Returns a 2-element `long[]`: `[handleId, httpStatus]`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeOpenDownload(
    mut env: JNIEnv,
    _class: JClass,
    ip: JString,
    port: jint,
    path_and_query: JString,
) -> jlongArray {
    let make_pair = |env: &mut JNIEnv, a: i64, b: i64| -> jlongArray {
        let Ok(arr) = env.new_long_array(2) else {
            return std::ptr::null_mut();
        };
        let _ = env.set_long_array_region(&arr, 0, &[a, b]);
        arr.into_raw()
    };

    let Some(ip) = get_string(&mut env, ip) else {
        return make_pair(&mut env, 0, -1);
    };
    let Some(path_and_query) = get_string(&mut env, path_and_query) else {
        return make_pair(&mut env, 0, -1);
    };
    let Ok(port) = u16::try_from(port) else {
        return make_pair(&mut env, 0, -1);
    };

    let (handle, status) = client::open_download(&ip, port, &path_and_query);
    make_pair(&mut env, handle as i64, i64::from(status))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeReadDownloadChunk(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    out_buf: JByteArray,
) -> jint {
    if handle <= 0 {
        return -1;
    }
    let Ok(cap) = env.get_array_length(&out_buf) else {
        return -1;
    };
    if cap <= 0 {
        return 0;
    }
    let mut tmp = vec![0u8; cap as usize];
    let n = client::read_download_chunk(handle as u64, &mut tmp);
    if n > 0 {
        // Reinterpret `&[u8]` as `&[i8]` for JNI `set_byte_array_region`.
        // SAFETY: `i8` and `u8` have identical size and alignment (1 byte).
        let signed = unsafe { std::slice::from_raw_parts(tmp.as_ptr() as *const i8, n as usize) };
        if env.set_byte_array_region(&out_buf, 0, signed).is_err() {
            return -1;
        }
    }
    n as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeCloseDownload(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle > 0 {
        client::close_download(handle as u64);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeCancelTransfer(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle > 0 {
        client::cancel_transfer(handle as u64);
    }
}

/// Starts the embedded HTTP/3 QUIC server. Returns `[handleId, boundPort]` (or `[0, 0]` on error).
#[cfg(feature = "server")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeStartServer(
    mut env: JNIEnv,
    _class: JClass,
    bind_host: JString,
    port: jint,
    cert_chain: JObjectArray,
    private_key_pkcs8_der: JByteArray,
    upstream_base_url: JString,
) -> jlongArray {
    let make_pair = |env: &mut JNIEnv, a: i64, b: i64| -> jlongArray {
        let Ok(arr) = env.new_long_array(2) else {
            return std::ptr::null_mut();
        };
        let _ = env.set_long_array_region(&arr, 0, &[a, b]);
        arr.into_raw()
    };

    let Some(bind_host) = get_string(&mut env, bind_host) else {
        return make_pair(&mut env, 0, 0);
    };
    let Some(upstream_base_url) = get_string(&mut env, upstream_base_url) else {
        return make_pair(&mut env, 0, 0);
    };
    let Ok(port) = u16::try_from(port) else {
        return make_pair(&mut env, 0, 0);
    };
    let Ok(key_der) = env.convert_byte_array(private_key_pkcs8_der) else {
        return make_pair(&mut env, 0, 0);
    };
    let Ok(chain_len) = env.get_array_length(&cert_chain) else {
        return make_pair(&mut env, 0, 0);
    };
    let mut certs = Vec::with_capacity(chain_len.max(0) as usize);
    for idx in 0..chain_len {
        let Ok(obj) = env.get_object_array_element(&cert_chain, idx) else {
            return make_pair(&mut env, 0, 0);
        };
        let byte_arr = JByteArray::from(obj);
        let Ok(der) = env.convert_byte_array(byte_arr) else {
            return make_pair(&mut env, 0, 0);
        };
        certs.push(der);
    }

    match server::start_server(&bind_host, port, certs, key_der, upstream_base_url) {
        Ok((handle, bound_port)) => make_pair(&mut env, handle as i64, i64::from(bound_port)),
        Err(_) => make_pair(&mut env, 0, 0),
    }
}

#[cfg(feature = "server")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_network_quic_NativeQuicBridge_nativeStopServer(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle > 0 {
        server::stop_server(handle as u64);
    }
}
