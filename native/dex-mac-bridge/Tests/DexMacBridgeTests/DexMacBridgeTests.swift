import XCTest
@testable import DexMacBridge

final class DexMacBridgeTests: XCTestCase {
    func testPasteboardPrivacyClassification() {
        let normal = classifyPasteboardPrivacy(typeIdentifiers: ["public.utf8-plain-text"])
        XCTAssertFalse(normal.isSensitive)

        let concealed = classifyPasteboardPrivacy(typeIdentifiers: [
            "public.utf8-plain-text",
            "org.nspasteboard.ConcealedType",
        ])
        XCTAssertTrue(concealed.concealed)
        XCTAssertTrue(concealed.isSensitive)

        let transient = classifyPasteboardPrivacy(typeIdentifiers: ["org.nspasteboard.TransientType"])
        XCTAssertTrue(transient.transient)
        XCTAssertTrue(transient.isSensitive)
    }

    func testRotatingBleUuidRotatesAndAcceptsSkew() {
        let secret = Data("dex-paired-session-shared-secret-32b!".utf8)
        let t0: UInt64 = 1_770_000_000
        let p0 = MacBleBeaconCrypto.buildPayload(secret: secret, epochSecs: t0)
        let p1 = MacBleBeaconCrypto.buildPayload(secret: secret, epochSecs: t0 + dexMacBleDefaultWindowSecs)

        XCTAssertEqual(p0.serviceUuid, "5fff015e-d9b8-46fd-a060-f6a012459b5c")
        XCTAssertEqual(p0.serviceUuid.count, 36)
        XCTAssertEqual(p0.manufacturerData.count, 10)
        XCTAssertNotEqual(p0.serviceUuid, p1.serviceUuid)
        XCTAssertEqual(p0.serviceUuidBytes[6] >> 4, 4)
        XCTAssertEqual(p0.serviceUuidBytes[8] >> 6, 2)

        XCTAssertTrue(
            MacBleBeaconCrypto.verifyRotatingUuid(
                secret: secret,
                candidate: p0.serviceUuidBytes,
                nowSecs: t0 + dexMacBleDefaultWindowSecs,
                skewBuckets: 1
            )
        )
        XCTAssertFalse(
            MacBleBeaconCrypto.verifyRotatingUuid(
                secret: Data("wrong".utf8),
                candidate: p0.serviceUuidBytes,
                nowSecs: t0,
                skewBuckets: 1
            )
        )
        // Verify saturating overflow guard near UInt64.max does not trap.
        let maxPayload = MacBleBeaconCrypto.buildPayload(secret: secret, epochSecs: UInt64.max, windowSecs: 1)
        XCTAssertTrue(
            MacBleBeaconCrypto.verifyRotatingUuid(
                secret: secret,
                candidate: maxPayload.serviceUuidBytes,
                nowSecs: UInt64.max,
                windowSecs: 1,
                skewBuckets: 1
            )
        )
    }

    func testPingCExport() {
        XCTAssertEqual(dex_mac_ping(), 1)
    }
}
