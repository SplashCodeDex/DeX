// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "DexMacBridge",
    platforms: [
        .macOS(.v13),
    ],
    products: [
        .library(
            name: "DexMacBridge",
            type: .dynamic,
            targets: ["DexMacBridge"]
        ),
    ],
    targets: [
        .target(
            name: "DexMacBridge",
            path: "Sources/DexMacBridge",
            linkerSettings: [
                .linkedFramework("AppKit"),
                .linkedFramework("CoreBluetooth"),
                .linkedFramework("CoreMedia"),
                .linkedFramework("CoreVideo"),
                .linkedFramework("Foundation"),
                .linkedFramework("IOKit"),
                .linkedFramework("Network"),
                .linkedFramework("ScreenCaptureKit"),
            ]
        ),
        .testTarget(
            name: "DexMacBridgeTests",
            dependencies: ["DexMacBridge"],
            path: "Tests/DexMacBridgeTests"
        ),
    ]
)
