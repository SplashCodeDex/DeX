import Foundation
#if os(macOS)
import AppKit
#endif

/// Matches `dex-win-bridge` `MediaSessionSnapshot` JSON schema for Two-Way "Now Playing".
public struct MacMediaSessionSnapshot: Codable, Equatable {
    public let sessionId: String
    public let appId: String
    public let title: String
    public let artist: String
    public let album: String
    public let durationMs: UInt64
    public let positionMs: UInt64
    public let status: String // "playing" | "paused" | "stopped" | "closed"
    public let canPlay: Bool
    public let canPause: Bool
    public let canNext: Bool
    public let canPrevious: Bool
    public let canSeek: Bool
    public let volumePct: UInt8

    enum CodingKeys: String, CodingKey {
        case sessionId = "session_id"
        case appId = "app_id"
        case title
        case artist
        case album
        case durationMs = "duration_ms"
        case positionMs = "position_ms"
        case status
        case canPlay = "can_play"
        case canPause = "can_pause"
        case canNext = "can_next"
        case canPrevious = "can_previous"
        case canSeek = "can_seek"
        case volumePct = "volume_pct"
    }
}

public struct MacMediaCommand: Codable, Equatable {
    public let action: String
    public let positionMs: UInt64?
    public let volumePct: UInt8?

    enum CodingKeys: String, CodingKey {
        case action
        case positionMs = "position_ms"
        case volumePct = "volume_pct"
    }
}

/// App-Store-safe macOS Now Playing bridge (uses public ScriptingBridge/AppleScript + system
/// volume commands with zero private `MediaRemote.framework` symbols).
public enum MacMediaBridge {
    private static let supportedPlayers: [(bundleId: String, appName: String)] = [
        ("com.apple.Music", "Music"),
        ("com.spotify.client", "Spotify"),
        ("org.videolan.vlc", "VLC"),
    ]

    public static func currentSession() -> MacMediaSessionSnapshot? {
        #if os(macOS)
        let running = Set(NSWorkspace.shared.runningApplications.compactMap { $0.bundleIdentifier })
        let volumePct = querySystemVolumePct()

        for (bundleId, appName) in supportedPlayers where running.contains(bundleId) {
            if let snap = queryAppleScriptPlayer(bundleId: bundleId, appName: appName, volumePct: volumePct) {
                return snap
            }
        }
        return nil
        #else
        return nil
        #endif
    }

    public static func sendCommand(_ cmd: MacMediaCommand) -> Bool {
        #if os(macOS)
        if cmd.action == "set_volume", let vol = cmd.volumePct {
            let clamped = min(100, Int(vol))
            return runAppleScript("set volume output volume \(clamped)") != nil
        }

        let running = Set(NSWorkspace.shared.runningApplications.compactMap { $0.bundleIdentifier })
        guard let target = supportedPlayers.first(where: { running.contains($0.bundleId) }) else {
            return false
        }
        let app = target.appName
        let script: String
        switch cmd.action {
        case "play":
            script = "tell application \"\(app)\" to play"
        case "pause":
            script = "tell application \"\(app)\" to pause"
        case "toggle_play_pause":
            script = "tell application \"\(app)\" to playpause"
        case "stop":
            script = "tell application \"\(app)\" to stop"
        case "next":
            script = "tell application \"\(app)\" to next track"
        case "previous":
            script = "tell application \"\(app)\" to previous track"
        case "seek":
            let secs = Double(cmd.positionMs ?? 0) / 1000.0
            script = "tell application \"\(app)\" to set player position to \(secs)"
        default:
            return false
        }
        return runAppleScript(script) != nil
        #else
        return false
        #endif
    }

    #if os(macOS)
    private static func querySystemVolumePct() -> UInt8 {
        guard let out = runAppleScript("output volume of (get volume settings)"),
              let v = Int(out.trimmingCharacters(in: .whitespacesAndNewlines))
        else { return 50 }
        return UInt8(min(100, max(0, v)))
    }

    private static func queryAppleScriptPlayer(
        bundleId: String,
        appName: String,
        volumePct: UInt8
    ) -> MacMediaSessionSnapshot? {
        let script = """
        tell application "\(appName)"
            set st to (player state as string)
            if st is "stopped" then
                return "stopped|||||0|0"
            end if
            set tName to name of current track
            set tArtist to artist of current track
            set tAlbum to album of current track
            set tDur to duration of current track
            set tPos to player position
            return st & "|" & tName & "|" & tArtist & "|" & tAlbum & "|" & (tDur as string) & "|" & (tPos as string)
        end tell
        """
        guard let raw = runAppleScript(script) else { return nil }
        let parts = raw.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        guard parts.count >= 6 else { return nil }
        let stateRaw = parts[0].lowercased()
        let status = stateRaw.contains("play") ? "playing" : (stateRaw.contains("pause") ? "paused" : "stopped")
        let durSec = Double(parts[4]) ?? 0
        let posSec = Double(parts[5]) ?? 0
        // Spotify reports duration in ms while Music reports seconds.
        let durMs: UInt64 = bundleId == "com.spotify.client"
            ? UInt64(max(0, durSec))
            : UInt64(max(0, durSec * 1000.0))
        let posMs = UInt64(max(0, posSec * 1000.0))

        return MacMediaSessionSnapshot(
            sessionId: bundleId,
            appId: bundleId,
            title: parts[1],
            artist: parts[2],
            album: parts[3],
            durationMs: durMs,
            positionMs: posMs,
            status: status,
            canPlay: true,
            canPause: true,
            canNext: true,
            canPrevious: true,
            canSeek: true,
            volumePct: volumePct
        )
    }

    private static func runAppleScript(_ source: String) -> String? {
        guard let appleScript = NSAppleScript(source: source) else { return nil }
        var errorDict: NSDictionary?
        let descriptor = appleScript.executeAndReturnError(&errorDict)
        if errorDict != nil { return nil }
        return descriptor.stringValue
    }
    #endif
}
