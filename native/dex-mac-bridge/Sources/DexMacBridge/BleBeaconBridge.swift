import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif
#if os(macOS)
import CoreBluetooth
#endif

/// Matches `native/dex-win-bridge/src/ble.rs` byte-for-byte so Android scans Windows and macOS
/// BLE proximity beacons identically.
public let dexMacBleBeaconDomain = Data("dex-ble-beacon-v1".utf8)
public let dexMacBleDefaultWindowSecs: UInt64 = 900
public let dexMacBlePayloadVersion: UInt8 = 1

public struct MacBleBeaconPayload: Codable, Equatable {
    public let serviceUuidBytes: [UInt8]
    public let serviceUuid: String
    public let bucket: UInt64
    public let expiresAtSecs: UInt64
    public let manufacturerData: [UInt8]

    enum CodingKeys: String, CodingKey {
        case serviceUuidBytes = "service_uuid_bytes"
        case serviceUuid = "service_uuid"
        case bucket
        case expiresAtSecs = "expires_at_secs"
        case manufacturerData = "manufacturer_data"
    }
}

public enum MacBleBeaconCrypto {
    public static func formatUuid(_ b: [UInt8]) -> String {
        precondition(b.count == 16)
        return String(
            format: "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x",
            b[0], b[1], b[2], b[3],
            b[4], b[5],
            b[6], b[7],
            b[8], b[9],
            b[10], b[11], b[12], b[13], b[14], b[15]
        )
    }

    public static func deriveUuidForBucket(secret: Data, bucket: UInt64) -> [UInt8] {
        var msg = Data()
        msg.append(dexMacBleBeaconDomain)
        var beBucket = bucket.bigEndian
        withUnsafeBytes(of: &beBucket) { msg.append(contentsOf: $0) }

        #if canImport(CryptoKit)
        let key = SymmetricKey(data: secret)
        let mac = HMAC<SHA256>.authenticationCode(for: msg, using: key)
        var uuid = Array(Data(mac).prefix(16))
        #else
        var uuid = Array(repeating: UInt8(0), count: 16)
        #endif

        uuid[6] = (uuid[6] & 0x0F) | 0x40
        uuid[8] = (uuid[8] & 0x3F) | 0x80
        return uuid
    }

    public static func buildPayload(
        secret: Data,
        epochSecs: UInt64,
        windowSecs: UInt64 = dexMacBleDefaultWindowSecs
    ) -> MacBleBeaconPayload {
        let w = max(1, windowSecs)
        let bucket = epochSecs / w
        let uuidBytes = deriveUuidForBucket(secret: secret, bucket: bucket)

        var mfgMsg = Data()
        mfgMsg.append(dexMacBleBeaconDomain)
        mfgMsg.append(Data(":mfg:".utf8))
        var beBucket = bucket.bigEndian
        withUnsafeBytes(of: &beBucket) { mfgMsg.append(contentsOf: $0) }

        var mfgBytes: [UInt8] = [dexMacBlePayloadVersion, 0x00]
        #if canImport(CryptoKit)
        let key = SymmetricKey(data: secret)
        let mac = HMAC<SHA256>.authenticationCode(for: mfgMsg, using: key)
        mfgBytes.append(contentsOf: Data(mac).prefix(8))
        #else
        mfgBytes.append(contentsOf: Array(repeating: UInt8(0), count: 8))
        #endif

        return MacBleBeaconPayload(
            serviceUuidBytes: uuidBytes,
            serviceUuid: formatUuid(uuidBytes),
            bucket: bucket,
            expiresAtSecs: (bucket &+ 1) &* w,
            manufacturerData: mfgBytes
        )
    }

    public static func verifyRotatingUuid(
        secret: Data,
        candidate: [UInt8],
        nowSecs: UInt64,
        windowSecs: UInt64 = dexMacBleDefaultWindowSecs,
        skewBuckets: UInt64 = 1
    ) -> Bool {
        guard candidate.count == 16 else { return false }
        let w = max(1, windowSecs)
        let center = nowSecs / w
        let start = center >= skewBuckets ? center - skewBuckets : 0
        let (sum, overflow) = center.addingReportingOverflow(skewBuckets)
        let end = overflow ? UInt64.max : sum

        var matched = false
        for b in start...end {
            let expected = deriveUuidForBucket(secret: secret, bucket: b)
            var diff: UInt8 = 0
            for i in 0..<16 {
                diff |= expected[i] ^ candidate[i]
            }
            if diff == 0 {
                matched = true
            }
        }
        return matched
    }
}

#if os(macOS)
public final class MacBleBeaconAdvertiser: NSObject, CBPeripheralManagerDelegate {
    public static let shared = MacBleBeaconAdvertiser()

    private let queue = DispatchQueue(label: "com.dexstudios.dex.ble.advertiser")
    private var manager: CBPeripheralManager?
    private var desiredUuid: CBUUID?
    private var desiredUuidString: String?

    public func start(payload: MacBleBeaconPayload) -> String {
        queue.sync {
            let uuid = CBUUID(string: payload.serviceUuid)
            self.desiredUuid = uuid
            self.desiredUuidString = payload.serviceUuid
            if self.manager == nil {
                self.manager = CBPeripheralManager(delegate: self, queue: self.queue)
            }
            if let mgr = self.manager, mgr.state == .poweredOn {
                mgr.stopAdvertising()
                mgr.startAdvertising([
                    CBAdvertisementDataServiceUUIDsKey: [uuid],
                ])
            }
            return payload.serviceUuid
        }
    }

    public func stop() -> Bool {
        queue.sync {
            self.desiredUuid = nil
            self.desiredUuidString = nil
            self.manager?.stopAdvertising()
            return true
        }
    }

    public func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        guard peripheral.state == .poweredOn, let uuid = desiredUuid else { return }
        peripheral.stopAdvertising()
        peripheral.startAdvertising([
            CBAdvertisementDataServiceUUIDsKey: [uuid],
        ])
    }
}
#endif
