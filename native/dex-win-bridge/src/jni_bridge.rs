//! JNI entry points for `com.dexstudios.dex.platform.windows.NativeWinBridge`.

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jlong, jstring};

use crate::ffi::{
    battery_status_json_internal, ble_payload_json_internal, ble_start_internal, ble_stop_internal,
    capture_list_windows_json_internal, capture_start_json_internal, capture_stop_internal,
    clipboard_read_json_internal, clipboard_write_png_internal, clipboard_write_text_internal,
    doctor_report_json_internal, smtc_command_json_internal, smtc_state_json_internal,
};

fn get_string(env: &mut JNIEnv, s: JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(&s).ok().map(Into::into)
}

fn ret_string(env: JNIEnv, value: Option<String>) -> jstring {
    let Some(s) = value else {
        return std::ptr::null_mut();
    };
    env.new_string(s)
        .map(JString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativePing(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    JNI_TRUE
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeGetBatteryStatusJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    ret_string(env, Some(battery_status_json_internal()))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeRunConnectionDoctorJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    ret_string(env, Some(doctor_report_json_internal()))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeBuildBleBeaconJson(
    env: JNIEnv,
    _class: JClass,
    secret: JByteArray,
    epoch_secs: jlong,
    window_secs: jlong,
) -> jstring {
    let Ok(bytes) = env.convert_byte_array(secret) else {
        return std::ptr::null_mut();
    };
    if bytes.is_empty() {
        return std::ptr::null_mut();
    }
    ret_string(
        env,
        Some(ble_payload_json_internal(
            &bytes,
            epoch_secs.max(0) as u64,
            window_secs.max(0) as u64,
        )),
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeStartBleBeacon(
    env: JNIEnv,
    _class: JClass,
    secret: JByteArray,
    epoch_secs: jlong,
    window_secs: jlong,
) -> jstring {
    let Ok(bytes) = env.convert_byte_array(secret) else {
        return std::ptr::null_mut();
    };
    if bytes.is_empty() {
        return std::ptr::null_mut();
    }
    ret_string(
        env,
        ble_start_internal(&bytes, epoch_secs.max(0) as u64, window_secs.max(0) as u64),
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeStopBleBeacon(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if ble_stop_internal() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeReadClipboardJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    ret_string(env, clipboard_read_json_internal())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeWriteClipboardText(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
) -> jboolean {
    let Some(s) = get_string(&mut env, text) else {
        return JNI_FALSE;
    };
    if clipboard_write_text_internal(&s) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeWriteClipboardPng(
    env: JNIEnv,
    _class: JClass,
    png_bytes: JByteArray,
) -> jboolean {
    let Ok(buf) = env.convert_byte_array(png_bytes) else {
        return JNI_FALSE;
    };
    if clipboard_write_png_internal(&buf) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeGetSmtcStateJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    ret_string(env, smtc_state_json_internal())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeSendSmtcCommandJson(
    mut env: JNIEnv,
    _class: JClass,
    cmd_json: JString,
) -> jboolean {
    let Some(s) = get_string(&mut env, cmd_json) else {
        return JNI_FALSE;
    };
    if smtc_command_json_internal(&s) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeListCaptureWindowsJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    ret_string(env, capture_list_windows_json_internal())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeStartCaptureJson(
    mut env: JNIEnv,
    _class: JClass,
    cfg_json: JString,
) -> jboolean {
    let Some(s) = get_string(&mut env, cfg_json) else {
        return JNI_FALSE;
    };
    if capture_start_json_internal(&s) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_platform_windows_NativeWinBridge_nativeStopCapture(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if capture_stop_internal() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}
