import Foundation
#if os(macOS)
import Darwin
import Network
#endif

public struct MacDiagnosticCheck: Codable, Equatable {
    public let id: String
    public let title: String
    public let severity: String // "pass" | "warn" | "fail"
    public let details: String
    public let fixHint: String

    enum CodingKeys: String, CodingKey {
        case id
        case title
        case severity
        case details
        case fixHint = "fix_hint"
    }
}

public struct MacConnectionDoctorReport: Codable, Equatable {
    public let platform: String
    public let overallOk: Bool
    public let checks: [MacDiagnosticCheck]

    enum CodingKeys: String, CodingKey {
        case platform
        case overallOk = "overall_ok"
        case checks
    }
}

public enum MacDiagnosticsBridge {
    public static func runDoctor() -> MacConnectionDoctorReport {
        var checks: [MacDiagnosticCheck] = []
        checks.append(probeApplicationFirewall())
        checks.append(probeVpnInterfaces())
        checks.append(probeLocalNetworkBonjour())

        let overallOk = !checks.contains(where: { $0.severity == "fail" })
        return MacConnectionDoctorReport(
            platform: "macos",
            overallOk: overallOk,
            checks: checks
        )
    }

    private static func probeApplicationFirewall() -> MacDiagnosticCheck {
        #if os(macOS)
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: "/usr/libexec/ApplicationFirewall/socketfilterfw")
        proc.arguments = ["--getglobalstate"]
        let pipe = Pipe()
        proc.standardOutput = pipe
        proc.standardError = pipe
        do {
            try proc.run()
            proc.waitUntilExit()
            let output = String(data: pipe.fileHandleForReading.readDataToEndOfFile(), encoding: .utf8) ?? ""
            let lower = output.lowercased()
            if lower.contains("disabled") {
                return MacDiagnosticCheck(
                    id: "macos_firewall",
                    title: "macOS Application Firewall",
                    severity: "pass",
                    details: "macOS Application Firewall is disabled; inbound LAN transfers are allowed.",
                    fixHint: ""
                )
            }
            if lower.contains("block all") {
                return MacDiagnosticCheck(
                    id: "macos_firewall",
                    title: "macOS Application Firewall",
                    severity: "fail",
                    details: "macOS Firewall is set to 'Block all incoming connections'.",
                    fixHint: "Open System Settings -> Network -> Firewall -> Options and disable 'Block all incoming connections', then allow DeX."
                )
            }
            return MacDiagnosticCheck(
                id: "macos_firewall",
                title: "macOS Application Firewall",
                severity: "pass",
                details: "macOS Application Firewall is enabled (normal mode). Ensure DeX is permitted in Firewall Options if discovery fails.",
                fixHint: ""
            )
        } catch {
            return MacDiagnosticCheck(
                id: "macos_firewall",
                title: "macOS Application Firewall",
                severity: "warn",
                details: "Could not inspect macOS Application Firewall state.",
                fixHint: "Check System Settings -> Network -> Firewall -> Options and allow DeX."
            )
        }
        #else
        return MacDiagnosticCheck(
            id: "macos_firewall",
            title: "macOS Application Firewall",
            severity: "pass",
            details: "Non-macOS host stub.",
            fixHint: ""
        )
        #endif
    }

    private static func probeVpnInterfaces() -> MacDiagnosticCheck {
        #if os(macOS)
        var ifaddrPtr: UnsafeMutablePointer<ifaddrs>?
        var vpnIfaces: [String] = []
        if getifaddrs(&ifaddrPtr) == 0, let first = ifaddrPtr {
            defer { freeifaddrs(first) }
            var cursor: UnsafeMutablePointer<ifaddrs>? = first
            while let cur = cursor {
                let name = String(cString: cur.pointee.ifa_name)
                let flags = Int32(cur.pointee.ifa_flags)
                let isUp = (flags & IFF_UP) != 0 && (flags & IFF_RUNNING) != 0
                if isUp, let addr = cur.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) {
                    if name.hasPrefix("utun") || name.hasPrefix("ppp") || name.hasPrefix("ipsec") {
                        if !vpnIfaces.contains(name) {
                            vpnIfaces.append(name)
                        }
                    }
                }
                cursor = cur.pointee.ifa_next
            }
        }
        if vpnIfaces.isEmpty {
            return MacDiagnosticCheck(
                id: "vpn_routing",
                title: "VPN & Tunnel Interfaces",
                severity: "pass",
                details: "No active IPv4 VPN tunnel interfaces detected.",
                fixHint: ""
            )
        }
        return MacDiagnosticCheck(
            id: "vpn_routing",
            title: "VPN & Tunnel Interfaces",
            severity: "warn",
            details: "Active tunnel interface(s) found: \(vpnIfaces.joined(separator: ", ")). Full-tunnel VPNs may isolate local Wi-Fi devices.",
            fixHint: "Enable 'Allow local network access' in your VPN client if devices cannot discover each other."
        )
        #else
        return MacDiagnosticCheck(
            id: "vpn_routing",
            title: "VPN & Tunnel Interfaces",
            severity: "pass",
            details: "Non-macOS host stub.",
            fixHint: ""
        )
        #endif
    }

    private static func probeLocalNetworkBonjour() -> MacDiagnosticCheck {
        #if os(macOS)
        let queue = DispatchQueue(label: "com.dexstudios.dex.doctor.bonjour")
        let browser = NWBrowser(for: .bonjour(type: "_dex._tcp", domain: nil), using: .tcp)
        let sem = DispatchSemaphore(value: 0)
        let lock = NSLock()
        var stateResult: String = "timeout"
        var signaled = false

        let finishOnce: (String) -> Void = { result in
            lock.lock()
            let shouldSignal = !signaled
            if shouldSignal {
                stateResult = result
                signaled = true
            }
            lock.unlock()
            if shouldSignal {
                sem.signal()
            }
        }

        browser.stateUpdateHandler = { state in
            switch state {
            case .ready:
                finishOnce("ready")
            case .failed(let err):
                finishOnce("failed:\(err)")
            case .waiting(let err):
                finishOnce("waiting:\(err)")
            default:
                break
            }
        }
        browser.start(queue: queue)
        _ = sem.wait(timeout: .now() + .milliseconds(400))
        browser.cancel()

        lock.lock()
        let finalState = stateResult
        lock.unlock()

        if finalState == "ready" {
            return MacDiagnosticCheck(
                id: "macos_local_network",
                title: "macOS Local Network & Bonjour",
                severity: "pass",
                details: "Local Network Bonjour discovery is permitted and active.",
                fixHint: ""
            )
        }
        return MacDiagnosticCheck(
            id: "macos_local_network",
            title: "macOS Local Network & Bonjour",
            severity: "fail",
            details: "Bonjour browse did not reach ready state (\(finalState)).",
            fixHint: "Open System Settings -> Privacy & Security -> Local Network and enable access for DeX."
        )
        #else
        return MacDiagnosticCheck(
            id: "macos_local_network",
            title: "macOS Local Network & Bonjour",
            severity: "pass",
            details: "Non-macOS host stub.",
            fixHint: ""
        )
        #endif
    }
}
