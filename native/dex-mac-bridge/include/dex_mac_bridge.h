#ifndef DEX_MAC_BRIDGE_H
#define DEX_MAC_BRIDGE_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef void (*dex_mac_video_frame_cb)(
    const uint8_t *bgra_data,
    size_t data_len,
    uint32_t width,
    uint32_t height,
    uint32_t stride,
    uint64_t pts_us,
    void *user_data
);

typedef void (*dex_mac_audio_chunk_cb)(
    const float *pcm_f32,
    size_t sample_count,
    uint32_t sample_rate,
    uint16_t channels,
    uint64_t pts_us,
    void *user_data
);

/* Lifecycle & memory */
int32_t dex_mac_ping(void);
void dex_mac_free_string(char *ptr);

/* NSPasteboard clipboard & privacy guard */
int64_t dex_mac_clipboard_change_count(void);
char *dex_mac_clipboard_read_json(void);
int32_t dex_mac_clipboard_write_text(const char *text_utf8);
int32_t dex_mac_clipboard_write_png(const uint8_t *png_bytes, size_t len);
char *dex_mac_frontmost_bundle_id(void);

/* CoreBluetooth rotating BLE proximity beacon */
char *dex_mac_ble_build_payload_json(
    const uint8_t *secret,
    size_t secret_len,
    uint64_t epoch_secs,
    uint64_t window_secs
);
char *dex_mac_ble_start_beacon(
    const uint8_t *secret,
    size_t secret_len,
    uint64_t epoch_secs,
    uint64_t window_secs
);
int32_t dex_mac_ble_stop_beacon(void);

/* IOKit laptop battery telemetry */
char *dex_mac_battery_status_json(void);

/* macOS Connection Doctor diagnostics */
char *dex_mac_connection_doctor_json(void);

/* Now Playing media bridge */
char *dex_mac_media_state_json(void);
int32_t dex_mac_media_send_command(const char *cmd_json);

/* ScreenCaptureKit Play on Phone window capture */
char *dex_mac_capture_list_windows_json(void);
int32_t dex_mac_capture_start(
    uint32_t window_id,
    uint32_t max_width,
    uint32_t max_height,
    uint32_t target_fps,
    int32_t capture_audio,
    dex_mac_video_frame_cb video_cb,
    dex_mac_audio_chunk_cb audio_cb,
    void *user_data
);
int32_t dex_mac_capture_stop(void);

#ifdef __cplusplus
}
#endif

#endif /* DEX_MAC_BRIDGE_H */
