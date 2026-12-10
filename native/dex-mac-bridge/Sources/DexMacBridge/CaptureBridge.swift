import Foundation
#if os(macOS)
import CoreMedia
import CoreVideo
import ScreenCaptureKit
#endif

public struct MacCaptureWindowInfo: Codable, Equatable {
    public let windowId: UInt32
    public let title: String
    public let bundleId: String
    public let width: UInt32
    public let height: UInt32
    public let isOnScreen: Bool

    enum CodingKeys: String, CodingKey {
        case windowId = "window_id"
        case title
        case bundleId = "bundle_id"
        case width
        case height
        case isOnScreen = "is_on_screen"
    }
}

public typealias MacVideoFrameCallback = @convention(c) (
    UnsafePointer<UInt8>?,
    UInt,
    UInt32,
    UInt32,
    UInt32,
    UInt64,
    UnsafeMutableRawPointer?
) -> Void

public typealias MacAudioChunkCallback = @convention(c) (
    UnsafePointer<Float>?,
    UInt,
    UInt32,
    UInt16,
    UInt64,
    UnsafeMutableRawPointer?
) -> Void

#if os(macOS)
@available(macOS 13.0, *)
public final class MacScreenCaptureBridge: NSObject, SCStreamOutput {
    public static let shared = MacScreenCaptureBridge()

    private let outputQueue = DispatchQueue(label: "com.dexstudios.dex.screencapture.output")
    private var stream: SCStream?
    private var videoCb: MacVideoFrameCallback?
    private var audioCb: MacAudioChunkCallback?
    private var userData: UnsafeMutableRawPointer?

    public func listShareableWindows() -> [MacCaptureWindowInfo] {
        let sem = DispatchSemaphore(value: 0)
        var results: [MacCaptureWindowInfo] = []

        SCShareableContent.getExcludingDesktopWindows(true, onScreenWindowsOnly: true) { content, _ in
            defer { sem.signal() }
            guard let windows = content?.windows else { return }
            results = windows.compactMap { win in
                let title = win.title ?? ""
                if title.isEmpty { return nil }
                let rect = win.frame
                if rect.width < 16 || rect.height < 16 { return nil }
                return MacCaptureWindowInfo(
                    windowId: win.windowID,
                    title: title,
                    bundleId: win.owningApplication?.bundleIdentifier ?? "",
                    width: UInt32(rect.width),
                    height: UInt32(rect.height),
                    isOnScreen: win.isOnScreen
                )
            }
        }
        _ = sem.wait(timeout: .now() + .seconds(3))
        return results
    }

    public func start(
        windowId: UInt32,
        maxWidth: UInt32,
        maxHeight: UInt32,
        targetFps: UInt32,
        captureAudio: Bool,
        videoCb: MacVideoFrameCallback?,
        audioCb: MacAudioChunkCallback?,
        userData: UnsafeMutableRawPointer?
    ) -> Bool {
        _ = stop()

        let sem = DispatchSemaphore(value: 0)
        var started = false

        SCShareableContent.getExcludingDesktopWindows(true, onScreenWindowsOnly: true) { [weak self] content, _ in
            guard let self = self,
                  let target = content?.windows.first(where: { $0.windowID == windowId })
            else {
                sem.signal()
                return
            }

            let filter = SCContentFilter(desktopIndependentWindow: target)
            let cfg = SCStreamConfiguration()
            cfg.width = Int(max(64, maxWidth))
            cfg.height = Int(max(64, maxHeight))
            cfg.pixelFormat = kCVPixelFormatType_32BGRA
            cfg.minimumFrameInterval = CMTime(value: 1, timescale: CMTimeScale(max(1, targetFps)))
            cfg.queueDepth = 4
            cfg.capturesAudio = captureAudio
            cfg.sampleRate = 48_000
            cfg.channelCount = 2

            let stream = SCStream(filter: filter, configuration: cfg, delegate: nil)
            self.videoCb = videoCb
            self.audioCb = audioCb
            self.userData = userData

            do {
                try stream.addStreamOutput(self, type: .screen, sampleHandlerQueue: self.outputQueue)
                if captureAudio {
                    try stream.addStreamOutput(self, type: .audio, sampleHandlerQueue: self.outputQueue)
                }
                stream.startCapture { err in
                    if err == nil {
                        self.stream = stream
                        started = true
                    }
                    sem.signal()
                }
            } catch {
                sem.signal()
            }
        }

        _ = sem.wait(timeout: .now() + .seconds(5))
        return started
    }

    public func stop() -> Bool {
        if let active = stream {
            let sem = DispatchSemaphore(value: 0)
            active.stopCapture { _ in
                sem.signal()
            }
            _ = sem.wait(timeout: .now() + .seconds(2))
            stream = nil
        }
        // Synchronize callback teardown on `outputQueue` so no in-flight sample handler can race or UAF.
        outputQueue.sync {
            self.videoCb = nil
            self.audioCb = nil
            self.userData = nil
        }
        return true
    }

    public func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard sampleBuffer.isValid else { return }
        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let ptsUs = pts.isValid && pts.seconds.isFinite && pts.seconds >= 0
            ? UInt64(pts.seconds * 1_000_000.0)
            : 0

        switch type {
        case .screen:
            guard let cb = videoCb,
                  let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer)
            else { return }
            CVPixelBufferLockBaseAddress(pixelBuffer, .readOnly)
            defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, .readOnly) }
            guard let base = CVPixelBufferGetBaseAddress(pixelBuffer) else { return }
            let width = UInt32(CVPixelBufferGetWidth(pixelBuffer))
            let height = UInt32(CVPixelBufferGetHeight(pixelBuffer))
            let stride = UInt32(CVPixelBufferGetBytesPerRow(pixelBuffer))
            let len = UInt(stride) * UInt(height)
            cb(base.assumingMemoryBound(to: UInt8.self), len, width, height, stride, ptsUs, userData)

        case .audio:
            guard let cb = audioCb,
                  let block = CMSampleBufferGetDataBuffer(sampleBuffer)
            else { return }
            var lengthAtOffset: Int = 0
            var totalLength: Int = 0
            var dataPtr: UnsafeMutablePointer<Int8>?
            let status = CMBlockBufferGetDataPointer(
                block,
                atOffset: 0,
                lengthAtOffsetOut: &lengthAtOffset,
                totalLengthOut: &totalLength,
                dataPointerOut: &dataPtr
            )
            guard status == kCMBlockBufferNoErr, totalLength >= MemoryLayout<Float>.size else { return }
            let floatCount = totalLength / MemoryLayout<Float>.size
            if let ptr = dataPtr, lengthAtOffset >= totalLength {
                ptr.withMemoryRebound(to: Float.self, capacity: floatCount) { fptr in
                    cb(fptr, UInt(floatCount), 48_000, 2, ptsUs, userData)
                }
            } else {
                var contiguous = [Float](repeating: 0, count: floatCount)
                let copyStatus = contiguous.withUnsafeMutableBytes { rawBuf -> OSStatus in
                    guard let base = rawBuf.baseAddress else { return kCMBlockBufferBadPointerParameterErr }
                    return CMBlockBufferCopyDataBytes(
                        block,
                        atOffset: 0,
                        dataLength: floatCount * MemoryLayout<Float>.size,
                        destination: base
                    )
                }
                if copyStatus == kCMBlockBufferNoErr {
                    contiguous.withUnsafeBufferPointer { fbuf in
                        cb(fbuf.baseAddress, UInt(floatCount), 48_000, 2, ptsUs, userData)
                    }
                }
            }

        @unknown default:
            break
        }
    }
}
#endif
