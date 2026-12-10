import Foundation
#if canImport(Darwin)
import Darwin
#elseif canImport(Glibc)
import Glibc
#endif

private func allocCString(_ string: String) -> UnsafeMutablePointer<CChar>? {
    return strdup(string)
}

private func encodeJsonCString<T: Encodable>(_ value: T) -> UnsafeMutablePointer<CChar>? {
    let encoder = JSONEncoder()
    guard let data = try? encoder.encode(value),
          let str = String(data: data, encoding: .utf8)
    else { return nil }
    return allocCString(str)
}

@_cdecl("dex_mac_ping")
public func dex_mac_ping() -> Int32 {
    return 1
}

@_cdecl("dex_mac_free_string")
public func dex_mac_free_string(_ ptr: UnsafeMutablePointer<CChar>?) {
    if let p = ptr {
        free(p)
    }
}

@_cdecl("dex_mac_clipboard_change_count")
public func dex_mac_clipboard_change_count() -> Int64 {
    return MacClipboardBridge.changeCount()
}

@_cdecl("dex_mac_clipboard_read_json")
public func dex_mac_clipboard_read_json() -> UnsafeMutablePointer<CChar>? {
    return encodeJsonCString(MacClipboardBridge.readSnapshot())
}

@_cdecl("dex_mac_clipboard_write_text")
public func dex_mac_clipboard_write_text(_ textUtf8: UnsafePointer<CChar>?) -> Int32 {
    guard let ptr = textUtf8 else { return 0 }
    return MacClipboardBridge.writeText(String(cString: ptr)) ? 1 : 0
}

@_cdecl("dex_mac_clipboard_write_png")
public func dex_mac_clipboard_write_png(_ pngBytes: UnsafePointer<UInt8>?, _ len: UInt) -> Int32 {
    guard let ptr = pngBytes, len > 0 else { return 0 }
    let data = Data(bytes: ptr, count: Int(len))
    return MacClipboardBridge.writePng(data) ? 1 : 0
}

@_cdecl("dex_mac_frontmost_bundle_id")
public func dex_mac_frontmost_bundle_id() -> UnsafeMutablePointer<CChar>? {
    guard let id = MacClipboardBridge.frontmostBundleIdentifier() else { return nil }
    return allocCString(id)
}

@_cdecl("dex_mac_ble_build_payload_json")
public func dex_mac_ble_build_payload_json(
    _ secret: UnsafePointer<UInt8>?,
    _ secretLen: UInt,
    _ epochSecs: UInt64,
    _ windowSecs: UInt64
) -> UnsafeMutablePointer<CChar>? {
    guard let ptr = secret, secretLen > 0 else { return nil }
    let data = Data(bytes: ptr, count: Int(secretLen))
    let window = windowSecs == 0 ? dexMacBleDefaultWindowSecs : windowSecs
    let payload = MacBleBeaconCrypto.buildPayload(secret: data, epochSecs: epochSecs, windowSecs: window)
    return encodeJsonCString(payload)
}

@_cdecl("dex_mac_ble_start_beacon")
public func dex_mac_ble_start_beacon(
    _ secret: UnsafePointer<UInt8>?,
    _ secretLen: UInt,
    _ epochSecs: UInt64,
    _ windowSecs: UInt64
) -> UnsafeMutablePointer<CChar>? {
    guard let ptr = secret, secretLen > 0 else { return nil }
    let data = Data(bytes: ptr, count: Int(secretLen))
    let window = windowSecs == 0 ? dexMacBleDefaultWindowSecs : windowSecs
    let payload = MacBleBeaconCrypto.buildPayload(secret: data, epochSecs: epochSecs, windowSecs: window)
    #if os(macOS)
    let uuid = MacBleBeaconAdvertiser.shared.start(payload: payload)
    return allocCString(uuid)
    #else
    return allocCString(payload.serviceUuid)
    #endif
}

@_cdecl("dex_mac_ble_stop_beacon")
public func dex_mac_ble_stop_beacon() -> Int32 {
    #if os(macOS)
    return MacBleBeaconAdvertiser.shared.stop() ? 1 : 0
    #else
    return 1
    #endif
}

@_cdecl("dex_mac_battery_status_json")
public func dex_mac_battery_status_json() -> UnsafeMutablePointer<CChar>? {
    return encodeJsonCString(MacBatteryBridge.queryStatus())
}

@_cdecl("dex_mac_connection_doctor_json")
public func dex_mac_connection_doctor_json() -> UnsafeMutablePointer<CChar>? {
    return encodeJsonCString(MacDiagnosticsBridge.runDoctor())
}

@_cdecl("dex_mac_media_state_json")
public func dex_mac_media_state_json() -> UnsafeMutablePointer<CChar>? {
    guard let snap = MacMediaBridge.currentSession() else {
        return allocCString("null")
    }
    return encodeJsonCString(snap)
}

@_cdecl("dex_mac_media_send_command")
public func dex_mac_media_send_command(_ cmdJson: UnsafePointer<CChar>?) -> Int32 {
    guard let ptr = cmdJson,
          let data = String(cString: ptr).data(using: .utf8),
          let cmd = try? JSONDecoder().decode(MacMediaCommand.self, from: data)
    else { return 0 }
    return MacMediaBridge.sendCommand(cmd) ? 1 : 0
}

@_cdecl("dex_mac_capture_list_windows_json")
public func dex_mac_capture_list_windows_json() -> UnsafeMutablePointer<CChar>? {
    #if os(macOS)
    let list = MacScreenCaptureBridge.shared.listShareableWindows()
    return encodeJsonCString(list)
    #else
    return allocCString("[]")
    #endif
}

@_cdecl("dex_mac_capture_start")
public func dex_mac_capture_start(
    _ windowId: UInt32,
    _ maxWidth: UInt32,
    _ maxHeight: UInt32,
    _ targetFps: UInt32,
    _ captureAudio: Int32,
    _ videoCb: MacVideoFrameCallback?,
    _ audioCb: MacAudioChunkCallback?,
    _ userData: UnsafeMutableRawPointer?
) -> Int32 {
    #if os(macOS)
    let ok = MacScreenCaptureBridge.shared.start(
        windowId: windowId,
        maxWidth: maxWidth,
        maxHeight: maxHeight,
        targetFps: targetFps,
        captureAudio: captureAudio != 0,
        videoCb: videoCb,
        audioCb: audioCb,
        userData: userData
    )
    return ok ? 1 : 0
    #else
    return 0
    #endif
}

@_cdecl("dex_mac_capture_stop")
public func dex_mac_capture_stop() -> Int32 {
    #if os(macOS)
    return MacScreenCaptureBridge.shared.stop() ? 1 : 0
    #else
    return 1
    #endif
}
