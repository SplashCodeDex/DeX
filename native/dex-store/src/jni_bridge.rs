//! JNI entry points for `com.dexstudios.dex.core.data.NativeStoreBridge`.
//!
//! Shared identically between DeX Desktop (`core/data`) and Android (`DeX/app`).

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jint, jlong, jstring};

use crate::ffi::{
    clipboard_insert_json, clipboard_list_json, clipboard_reorder_pins_json,
    clipboard_set_pin_internal, clipboard_set_policy_json, close_store_internal,
    compact_store_internal, get_last_error, notif_record_json, notif_search_json,
    open_store_internal, photo_find_backup_internal, photo_record_backup_json,
    queue_cancel_all_internal, queue_cancel_internal, queue_enqueue_json,
    queue_mark_delivered_internal, queue_next_drain_json, queue_verify_integrity_json,
    timeline_query_json, timeline_upsert_json,
};

fn get_opt_string(env: &mut JNIEnv, s: JString) -> Option<String> {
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
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativePing(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    JNI_TRUE
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeGetLastError(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    ret_string(env, get_last_error())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeOpen(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    key32: JByteArray,
) -> jlong {
    let Some(path) = get_opt_string(&mut env, path) else {
        return 0;
    };
    let Ok(key_bytes) = env.convert_byte_array(key32) else {
        return 0;
    };
    open_store_internal(&path, &key_bytes) as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeClose(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle > 0 {
        close_store_internal(handle as u64);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeCompact(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    if handle > 0 && compact_store_internal(handle as u64) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeSetClipboardPolicy(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    policy_json: JString,
) -> jboolean {
    let Some(json) = get_opt_string(&mut env, policy_json) else {
        return JNI_FALSE;
    };
    if handle > 0 && clipboard_set_policy_json(handle as u64, &json) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeInsertClipboardItem(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    item_json: JString,
    now_ms: jlong,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let Some(json) = get_opt_string(&mut env, item_json) else {
        return std::ptr::null_mut();
    };
    ret_string(env, clipboard_insert_json(handle as u64, &json, now_ms))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeListClipboard(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    query: JString,
    now_ms: jlong,
    limit: jint,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let q = get_opt_string(&mut env, query);
    ret_string(
        env,
        clipboard_list_json(handle as u64, q.as_deref(), now_ms, limit.max(0) as usize),
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeSetClipboardPin(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    id: JString,
    pinned: jboolean,
) -> jboolean {
    let Some(id) = get_opt_string(&mut env, id) else {
        return JNI_FALSE;
    };
    if handle > 0 && clipboard_set_pin_internal(handle as u64, &id, pinned != 0) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeReorderClipboardPins(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    ids_json: JString,
) -> jboolean {
    let Some(ids_json) = get_opt_string(&mut env, ids_json) else {
        return JNI_FALSE;
    };
    if handle > 0 && clipboard_reorder_pins_json(handle as u64, &ids_json) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeUpsertTimeline(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    entry_json: JString,
) -> jboolean {
    let Some(json) = get_opt_string(&mut env, entry_json) else {
        return JNI_FALSE;
    };
    if handle > 0 && timeline_upsert_json(handle as u64, &json) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeQueryTimeline(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    query_json: JString,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let q = get_opt_string(&mut env, query_json).unwrap_or_default();
    ret_string(env, timeline_query_json(handle as u64, &q))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeEnqueueOffline(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    item_json: JString,
) -> jboolean {
    let Some(json) = get_opt_string(&mut env, item_json) else {
        return JNI_FALSE;
    };
    if handle > 0 && queue_enqueue_json(handle as u64, &json) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeNextDrainBatch(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    target_fingerprint: JString,
    lane_code: jint,
    now_ms: jlong,
    limit: jint,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let Some(fp) = get_opt_string(&mut env, target_fingerprint) else {
        return std::ptr::null_mut();
    };
    ret_string(
        env,
        queue_next_drain_json(handle as u64, &fp, lane_code, now_ms, limit.max(0) as usize),
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeVerifyQueueIntegrity(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    queue_id: JString,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let Some(id) = get_opt_string(&mut env, queue_id) else {
        return std::ptr::null_mut();
    };
    ret_string(env, queue_verify_integrity_json(handle as u64, &id))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeCancelQueueItem(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    queue_id: JString,
) -> jboolean {
    let Some(id) = get_opt_string(&mut env, queue_id) else {
        return JNI_FALSE;
    };
    if handle > 0 && queue_cancel_internal(handle as u64, &id) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeCancelAllQueue(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    target_fingerprint: JString,
) -> jint {
    if handle <= 0 {
        return -1;
    }
    let fp = get_opt_string(&mut env, target_fingerprint);
    queue_cancel_all_internal(handle as u64, fp.as_deref()) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeMarkQueueDelivered(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    queue_id: JString,
) -> jboolean {
    let Some(id) = get_opt_string(&mut env, queue_id) else {
        return JNI_FALSE;
    };
    if handle > 0 && queue_mark_delivered_internal(handle as u64, &id) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeRecordPhotoBackup(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    record_json: JString,
) -> jboolean {
    let Some(json) = get_opt_string(&mut env, record_json) else {
        return JNI_FALSE;
    };
    if handle > 0 && photo_record_backup_json(handle as u64, &json) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeFindPhotoBackup(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    media_id: JString,
    byte_size: jlong,
    mtime_ms: jlong,
    blake3_hex: JString,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let Some(media_id) = get_opt_string(&mut env, media_id) else {
        return std::ptr::null_mut();
    };
    let hash = get_opt_string(&mut env, blake3_hex);
    ret_string(
        env,
        photo_find_backup_internal(
            handle as u64,
            &media_id,
            byte_size.max(0) as u64,
            mtime_ms,
            hash.as_deref(),
        ),
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeRecordNotification(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    notif_json: JString,
) -> jboolean {
    let Some(json) = get_opt_string(&mut env, notif_json) else {
        return JNI_FALSE;
    };
    if handle > 0 && notif_record_json(handle as u64, &json) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_data_NativeStoreBridge_nativeSearchNotifications(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    query: JString,
    limit: jint,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let q = get_opt_string(&mut env, query);
    ret_string(
        env,
        notif_search_json(handle as u64, q.as_deref(), limit.max(0) as usize),
    )
}
