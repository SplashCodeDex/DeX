//! JNI entry points for `com.dexstudios.dex.core.media.NativeMediaBridge`.
//!
//! Shared identically between DeX Desktop (`core/*`) and Android (`DeX/app`).

use std::path::Path;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jbyteArray, jint, jlong, jstring};

use crate::ffi::{
    dex_media_mp4_abort, dex_media_mp4_finish, dex_media_pacer_destroy, internal_hasher_finalize,
    internal_hasher_new, internal_hasher_update, internal_mp4_create, internal_mp4_write_audio,
    internal_mp4_write_video, internal_pacer_create, internal_pacer_pop_ready, internal_pacer_push,
};
use crate::hash::{hash_bytes_hex, hash_file};
use crate::nal::{VideoCodec, summarize_annex_b};

fn get_string(env: &mut JNIEnv, s: JString) -> Option<String> {
    env.get_string(&s).ok().map(Into::into)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativePing(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    JNI_TRUE
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeHashBytesHex(
    env: JNIEnv,
    _class: JClass,
    data: JByteArray,
) -> jstring {
    let Ok(buf) = env.convert_byte_array(data) else {
        return std::ptr::null_mut();
    };
    match env.new_string(hash_bytes_hex(&buf)) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeHashFileHex(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    let Some(path) = get_string(&mut env, path) else {
        return std::ptr::null_mut();
    };
    let Ok(res) = hash_file(Path::new(&path)) else {
        return std::ptr::null_mut();
    };
    match env.new_string(res.blake3_hex) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeHasherOpen(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    internal_hasher_new() as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeHasherUpdate(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    data: JByteArray,
    len: jint,
) -> jboolean {
    if handle <= 0 || len < 0 {
        return JNI_FALSE;
    }
    let Ok(mut buf) = env.convert_byte_array(data) else {
        return JNI_FALSE;
    };
    let len = len as usize;
    if len > buf.len() {
        return JNI_FALSE;
    }
    buf.truncate(len);
    if internal_hasher_update(handle as u64, &buf) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeHasherFinishHex(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let Some(hex) = internal_hasher_finalize(handle as u64) else {
        return std::ptr::null_mut();
    };
    match env.new_string(hex) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeInspectAnnexB(
    env: JNIEnv,
    _class: JClass,
    codec: jint,
    data: JByteArray,
) -> jlong {
    let Ok(codec_u8) = u8::try_from(codec) else {
        return -1;
    };
    let Some(codec) = VideoCodec::from_u8(codec_u8) else {
        return -1;
    };
    let Ok(buf) = env.convert_byte_array(data) else {
        return -1;
    };
    let s = summarize_annex_b(codec, &buf);
    let mut flags: i64 = 0;
    if s.is_keyframe {
        flags |= 1 << 0;
    }
    if s.has_sps {
        flags |= 1 << 1;
    }
    if s.has_pps {
        flags |= 1 << 2;
    }
    if s.has_vps {
        flags |= 1 << 3;
    }
    flags | ((s.nal_count as i64) << 8)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativePacerCreate(
    _env: JNIEnv,
    _class: JClass,
    min_delay_us: jlong,
    max_delay_us: jlong,
    target_fps: jint,
    max_buffered_frames: jint,
) -> jlong {
    internal_pacer_create(
        min_delay_us.max(0) as u64,
        max_delay_us.max(0) as u64,
        target_fps.max(1) as u32,
        max_buffered_frames.max(2) as usize,
    ) as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativePacerPush(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    seq: jint,
    pts_us: jlong,
    arrival_us: jlong,
    is_keyframe: jboolean,
    data: JByteArray,
) -> jint {
    if handle <= 0 {
        return -1;
    }
    let Ok(buf) = env.convert_byte_array(data) else {
        return -1;
    };
    internal_pacer_push(
        handle as u64,
        seq as u32,
        pts_us.max(0) as u64,
        arrival_us.max(0) as u64,
        is_keyframe != 0,
        buf,
    ) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativePacerPopReady(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    now_us: jlong,
) -> jbyteArray {
    if handle <= 0 {
        return std::ptr::null_mut();
    }
    let Some(frame) = internal_pacer_pop_ready(handle as u64, now_us.max(0) as u64) else {
        return std::ptr::null_mut();
    };
    match env.byte_array_from_slice(&frame.data) {
        Ok(arr) => arr.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativePacerDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle > 0 {
        dex_media_pacer_destroy(handle as u64);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeMp4Create(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    width: jint,
    height: jint,
    fps: jint,
    audio_codec: jint,
    audio_sample_rate: jint,
    audio_channels: jint,
) -> jlong {
    let Some(path) = get_string(&mut env, path) else {
        return 0;
    };
    let (Ok(w), Ok(h)) = (u16::try_from(width), u16::try_from(height)) else {
        return 0;
    };
    internal_mp4_create(
        &path,
        w,
        h,
        fps.max(1) as u32,
        audio_codec.clamp(0, 255) as u8,
        audio_sample_rate.max(0) as u32,
        audio_channels.clamp(0, u16::MAX as i32) as u16,
    ) as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeMp4WriteVideoAnnexB(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    pts_us: jlong,
    data: JByteArray,
) -> jint {
    if handle <= 0 {
        return -1;
    }
    let Ok(buf) = env.convert_byte_array(data) else {
        return -1;
    };
    internal_mp4_write_video(handle as u64, pts_us.max(0) as u64, &buf) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeMp4WriteAudio(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    pts_us: jlong,
    data: JByteArray,
) -> jint {
    if handle <= 0 {
        return -1;
    }
    let Ok(buf) = env.convert_byte_array(data) else {
        return -1;
    };
    internal_mp4_write_audio(handle as u64, pts_us.max(0) as u64, &buf) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeMp4Finish(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    if handle > 0 && dex_media_mp4_finish(handle as u64) == 1 {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_dexstudios_dex_core_media_NativeMediaBridge_nativeMp4Abort(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle > 0 {
        dex_media_mp4_abort(handle as u64);
    }
}
