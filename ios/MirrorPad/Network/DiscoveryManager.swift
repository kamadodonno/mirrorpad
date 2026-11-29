import Foundation
import Darwin

struct DiscoveredHost: Equatable {
    let name: String
    let ip: String
    let tcpPort: UInt16
    let webPort: UInt16
    let audioEnabled: Bool
    let controlEnabled: Bool
    let isHotspotSuggestion: Bool
    var lastSeen: Date
}

final class DiscoveryManager: NSObject {

    var onHostsUpdated: (([DiscoveredHost]) -> Void)?

    private let queue = DispatchQueue(label: "com.mirrorpad.discovery")
    private var udpSocket: Int32 = -1
    private var readSource: DispatchSourceRead?
    private var netServiceBrowser: NetServiceBrowser?
    private var resolvingServices: [NetService] = []
    private var hostsByIp: [String: DiscoveredHost] = [:]
    private var cleanupTimer: DispatchSourceTimer?

    func start() {
        stop()
        seedHotspotSuggestion()
        startUdpListener()
        startBonjour()
        startCleanupTimer()
    }

    func stop() {
        cleanupTimer?.cancel()
        cleanupTimer = nil

        readSource?.cancel()
        readSource = nil

        if udpSocket >= 0 {
            Darwin.close(udpSocket)
            udpSocket = -1
        }

        netServiceBrowser?.stop()
        netServiceBrowser = nil
        resolvingServices.forEach { $0.stop() }
        resolvingServices.removeAll()
    }

    static func currentWiFiIpAddress() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            let flags = Int32(current.pointee.ifa_flags)
            let isUp = (flags & IFF_UP) != 0
            let isLoopback = (flags & IFF_LOOPBACK) != 0
            if isUp && !isLoopback,
               let addr = current.pointee.ifa_addr,
               addr.pointee.sa_family == UInt8(AF_INET) {
                let name = String(cString: current.pointee.ifa_name)
                if name == "en0" {
                    var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                    if getnameinfo(
                        addr,
                        socklen_t(addr.pointee.sa_len),
                        &hostname,
                        socklen_t(hostname.count),
                        nil,
                        0,
                        NI_NUMERICHOST
                    ) == 0 {
                        return String(cString: hostname)
                    }
                }
            }
            ptr = current.pointee.ifa_next
        }
        return nil
    }

    private func seedHotspotSuggestion() {
        guard let ip = DiscoveryManager.currentWiFiIpAddress() else { return }
        let parts = ip.split(separator: ".")
        guard parts.count == 4 else { return }
        let gateway = "\(parts[0]).\(parts[1]).\(parts[2]).1"
        if ip != gateway {
            let suggestion = DiscoveredHost(
                name: "Phone Hotspot Gateway (try if on hotspot)",
                ip: gateway,
                tcpPort: MirrorProtocol.tcpPort,
                webPort: MirrorProtocol.webPort,
                audioEnabled: true,
                controlEnabled: true,
                isHotspotSuggestion: true,
                lastSeen: Date()
            )
            queue.async {
                if self.hostsByIp[gateway] == nil {
                    self.hostsByIp[gateway] = suggestion
                    self.notifyHosts()
                }
            }
        }
    }

    private func startUdpListener() {
        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { return }

        var reuse: Int32 = 1
        Darwin.setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &reuse, socklen_t(MemoryLayout<Int32>.size))
        Darwin.setsockopt(fd, SOL_SOCKET, SO_REUSEPORT, &reuse, socklen_t(MemoryLayout<Int32>.size))

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = MirrorProtocol.discoveryUdpPort.bigEndian
        addr.sin_addr = in_addr(s_addr: INADDR_ANY.bigEndian)

        let bindResult = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.bind(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }

        guard bindResult == 0 else {
            Darwin.close(fd)
            return
        }

        udpSocket = fd
        let source = DispatchSource.makeReadSource(fileDescriptor: fd, queue: queue)
        source.setEventHandler { [weak self] in
            self?.readUdpPacket()
        }
        source.resume()
        readSource = source
    }

    private func readUdpPacket() {
        guard udpSocket >= 0 else { return }
        var buf = [UInt8](repeating: 0, count: 2048)
        var senderAddr = sockaddr_in()
        var addrLen = socklen_t(MemoryLayout<sockaddr_in>.size)

        let received = withUnsafeMutablePointer(to: &senderAddr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                Darwin.recvfrom(udpSocket, &buf, buf.count, 0, sa, &addrLen)
            }
        }
        guard received > 0 else { return }
        let data = Data(buf.prefix(received))
        guard let obj = try? JSONSerialization.jsonObject(with: data, options: []) as? [String: Any],
              (obj["app"] as? String) == "MirrorPad",
              let ip = obj["ip"] as? String else {
            return
        }

        let name = (obj["name"] as? String) ?? "Android Phone"
        let tcpPort = UInt16((obj["tcpPort"] as? Int) ?? Int(MirrorProtocol.tcpPort))
        let webPort = UInt16((obj["webPort"] as? Int) ?? Int(MirrorProtocol.webPort))
        let audio = (obj["audio"] as? Bool) ?? true
        let control = (obj["control"] as? Bool) ?? true

        let host = DiscoveredHost(
            name: name,
            ip: ip,
            tcpPort: tcpPort,
            webPort: webPort,
            audioEnabled: audio,
            controlEnabled: control,
            isHotspotSuggestion: false,
            lastSeen: Date()
        )
        hostsByIp[ip] = host
        notifyHosts()
    }

    private func startBonjour() {
        DispatchQueue.main.async {
            let browser = NetServiceBrowser()
            browser.delegate = self
            browser.searchForServices(ofType: MirrorProtocol.mdnsServiceType, inDomain: "local.")
            self.netServiceBrowser = browser
        }
    }

    private func startCleanupTimer() {
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 3.0, repeating: 3.0)
        timer.setEventHandler { [weak self] in
            guard let self = self else { return }
            let now = Date()
            var changed = false
            for (ip, host) in self.hostsByIp {
                if !host.isHotspotSuggestion && now.timeIntervalSince(host.lastSeen) > 8.0 {
                    self.hostsByIp.removeValue(forKey: ip)
                    changed = true
                }
            }
            if changed {
                self.notifyHosts()
            }
        }
        timer.resume()
        cleanupTimer = timer
    }

    private func notifyHosts() {
        let sorted = hostsByIp.values.sorted { a, b in
            if a.isHotspotSuggestion != b.isHotspotSuggestion {
                return !a.isHotspotSuggestion
            }
            return a.name < b.name
        }
        DispatchQueue.main.async {
            self.onHostsUpdated?(sorted)
        }
    }
}

extension DiscoveryManager: NetServiceBrowserDelegate, NetServiceDelegate {

    func netServiceBrowser(_ browser: NetServiceBrowser, didFind service: NetService, moreComing: Bool) {
        resolvingServices.append(service)
        service.delegate = self
        service.resolve(withTimeout: 5.0)
    }

    func netServiceDidResolveAddress(_ sender: NetService) {
        guard let addresses = sender.addresses else { return }
        for addrData in addresses {
            let ip: String? = addrData.withUnsafeBytes { rawPtr -> String? in
                guard let base = rawPtr.baseAddress else { return nil }
                let sa = base.assumingMemoryBound(to: sockaddr.self)
                if sa.pointee.sa_family == UInt8(AF_INET) {
                    var sin = base.assumingMemoryBound(to: sockaddr_in.self).pointee
                    var buffer = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
                    inet_ntop(AF_INET, &sin.sin_addr, &buffer, socklen_t(INET_ADDRSTRLEN))
                    return String(cString: buffer)
                }
                return nil
            }
            if let validIp = ip {
                let port = sender.port > 0 ? UInt16(sender.port) : MirrorProtocol.tcpPort
                let host = DiscoveredHost(
                    name: sender.name,
                    ip: validIp,
                    tcpPort: port,
                    webPort: MirrorProtocol.webPort,
                    audioEnabled: true,
                    controlEnabled: true,
                    isHotspotSuggestion: false,
                    lastSeen: Date()
                )
                queue.async {
                    self.hostsByIp[validIp] = host
                    self.notifyHosts()
                }
                break
            }
        }
    }
}
