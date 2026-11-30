import Foundation
import Network

protocol MirrorConnectionDelegate: AnyObject {
    func mirrorConnectionDidConnect()
    func mirrorConnectionDidDisconnect(errorMessage: String?)
    func mirrorConnectionDidReceiveVideoConfig(width: Int, height: Int, rotation: Int, sps: Data, pps: Data)
    func mirrorConnectionDidReceiveVideoFrame(annexB: Data, isKeyFrame: Bool, timestampUs: Int64)
    func mirrorConnectionDidReceiveAudioConfig(sampleRate: Int, channels: Int, bitsPerSample: Int, enabled: Bool)
    func mirrorConnectionDidReceiveAudioFrame(pcmData: Data)
    func mirrorConnectionDidReceiveServerStatus(
        audioEnabled: Bool,
        controlEnabled: Bool,
        accessibilityReady: Bool,
        expand43: Bool,
        canExpand43: Bool,
        canRotate: Bool,
        keepAwake: Bool,
        notifyBanner: Bool
    )
    func mirrorConnectionDidReceiveNotificationBanner(appName: String, title: String, text: String)
}

final class MirrorConnection {

    weak var delegate: MirrorConnectionDelegate?

    private var connection: NWConnection?
    private let netQueue = DispatchQueue(label: "com.mirrorpad.tcp")
    private var rxBuffer = Data()
    private var isStopped = false

    func connect(host: String, port: UInt16) {
        disconnect()
        isStopped = false
        rxBuffer.removeAll(keepingCapacity: false)

        guard let nwPort = NWEndpoint.Port(rawValue: port) else {
            delegate?.mirrorConnectionDidDisconnect(errorMessage: "Invalid port")
            return
        }

        let tcpOptions = NWProtocolTCP.Options()
        tcpOptions.noDelay = true
        tcpOptions.connectionTimeout = 6

        let params = NWParameters(tls: nil, tcp: tcpOptions)
        let conn = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: params)
        self.connection = conn

        conn.stateUpdateHandler = { [weak self] state in
            guard let self = self else { return }
            switch state {
            case .ready:
                DispatchQueue.main.async {
                    self.delegate?.mirrorConnectionDidConnect()
                }
                self.receiveNext()
            case .failed(let error):
                self.handleDisconnect(message: error.localizedDescription)
            case .cancelled:
                self.handleDisconnect(message: nil)
            case .waiting:
                break
            default:
                break
            }
        }

        conn.start(queue: netQueue)
    }

    func disconnect() {
        isStopped = true
        connection?.stateUpdateHandler = nil
        connection?.cancel()
        connection = nil
    }

    func sendTouch(pointerId: UInt8 = 0, action: MirrorProtocol.TouchAction, xNorm: Float, yNorm: Float) {
        let payload = MirrorProtocol.buildTouchPayload(pointerId: pointerId, xNorm: xNorm, yNorm: yNorm)
        let packet = MirrorProtocol.encodePacket(
            type: MirrorProtocol.typeTouchEvent,
            flags: action.rawValue,
            timestampUs: 0,
            payload: payload
        )
        sendRaw(packet)
    }

    func sendNav(_ action: MirrorProtocol.NavAction) {
        let packet = MirrorProtocol.encodePacket(
            type: MirrorProtocol.typeNavAction,
            flags: action.rawValue,
            timestampUs: 0,
            payload: Data()
        )
        sendRaw(packet)
    }

    func sendSetAudioEnabled(_ enabled: Bool) {
        let packet = MirrorProtocol.encodePacket(
            type: MirrorProtocol.typeSetAudioStream,
            flags: enabled ? 1 : 0,
            timestampUs: 0,
            payload: Data()
        )
        sendRaw(packet)
    }

    func sendSetExpand43(_ enabled: Bool) {
        let packet = MirrorProtocol.encodePacket(
            type: MirrorProtocol.typeSetExpand43,
            flags: enabled ? 1 : 0,
            timestampUs: 0,
            payload: Data()
        )
        sendRaw(packet)
    }

    func sendSetKeepAwake(_ enabled: Bool) {
        let packet = MirrorProtocol.encodePacket(
            type: MirrorProtocol.typeSetKeepAwake,
            flags: enabled ? 1 : 0,
            timestampUs: 0,
            payload: Data()
        )
        sendRaw(packet)
    }

    private func sendRaw(_ data: Data) {
        netQueue.async { [weak self] in
            guard let conn = self?.connection, !(self?.isStopped ?? true) else { return }
            conn.send(content: data, completion: .contentProcessed { _ in })
        }
    }

    private func receiveNext() {
        guard let conn = connection, !isStopped else { return }
        conn.receive(minimumIncompleteLength: 1, maximumLength: 131072) { [weak self] data, _, isComplete, error in
            guard let self = self, !self.isStopped else { return }
            if let chunk = data, !chunk.isEmpty {
                self.rxBuffer.append(chunk)
                self.parseAvailablePackets()
            }
            if let err = error {
                self.handleDisconnect(message: err.localizedDescription)
                return
            }
            if isComplete {
                self.handleDisconnect(message: "Connection closed by phone")
                return
            }
            self.receiveNext()
        }
    }

    private func parseAvailablePackets() {
        while rxBuffer.count >= MirrorProtocol.headerSize {
            let s = rxBuffer.startIndex
            guard rxBuffer[s] == MirrorProtocol.magic0 && rxBuffer[s + 1] == MirrorProtocol.magic1 else {
                handleDisconnect(message: "Stream sync error")
                return
            }

            let type = rxBuffer[s + 2]
            let flags = rxBuffer[s + 3]
            let timestamp = Int64(bitPattern: MirrorProtocol.readUInt64BE(rxBuffer, offset: 4))
            let length = Int(MirrorProtocol.readUInt32BE(rxBuffer, offset: 12))

            if length < 0 || length > 16 * 1024 * 1024 {
                handleDisconnect(message: "Corrupt packet length")
                return
            }

            let totalSize = MirrorProtocol.headerSize + length
            if rxBuffer.count < totalSize {
                return
            }

            let payload = rxBuffer.subdata(in: (s + MirrorProtocol.headerSize)..<(s + totalSize))
            rxBuffer.removeFirst(totalSize)
            if rxBuffer.isEmpty {
                rxBuffer = Data()
            }
            dispatchPacket(type: type, flags: flags, timestampUs: timestamp, payload: payload)
        }
    }

    private func dispatchPacket(type: UInt8, flags: UInt8, timestampUs: Int64, payload: Data) {
        switch type {
        case MirrorProtocol.typeVideoConfig:
            guard payload.count >= 9 else { return }
            let width = Int(MirrorProtocol.readUInt16BE(payload, offset: 0))
            let height = Int(MirrorProtocol.readUInt16BE(payload, offset: 2))
            let rotation = Int(payload[payload.startIndex + 4])
            let spsLen = Int(MirrorProtocol.readUInt16BE(payload, offset: 5))
            guard payload.count >= 9 + spsLen else { return }
            let spsStart = payload.startIndex + 7
            let sps = payload.subdata(in: spsStart..<(spsStart + spsLen))
            let ppsLen = Int(MirrorProtocol.readUInt16BE(payload, offset: 7 + spsLen))
            guard payload.count >= 9 + spsLen + ppsLen else { return }
            let ppsStart = spsStart + spsLen + 2
            let pps = payload.subdata(in: ppsStart..<(ppsStart + ppsLen))
            delegate?.mirrorConnectionDidReceiveVideoConfig(
                width: width,
                height: height,
                rotation: rotation,
                sps: sps,
                pps: pps
            )

        case MirrorProtocol.typeVideoFrame:
            let isKey = (flags & MirrorProtocol.flagKeyframe) != 0
            delegate?.mirrorConnectionDidReceiveVideoFrame(
                annexB: payload,
                isKeyFrame: isKey,
                timestampUs: timestampUs
            )

        case MirrorProtocol.typeAudioConfig:
            guard payload.count >= 6 else { return }
            let sampleRate = Int(MirrorProtocol.readUInt32BE(payload, offset: 0))
            let channels = Int(payload[payload.startIndex + 4])
            let bits = Int(payload[payload.startIndex + 5])
            let enabled = (flags & 0x01) != 0
            delegate?.mirrorConnectionDidReceiveAudioConfig(
                sampleRate: sampleRate,
                channels: channels,
                bitsPerSample: bits,
                enabled: enabled
            )

        case MirrorProtocol.typeAudioFrame:
            delegate?.mirrorConnectionDidReceiveAudioFrame(pcmData: payload)

        case MirrorProtocol.typeServerStatus:
            let audio = (flags & 0x01) != 0
            let control = (flags & 0x02) != 0
            let acc = (flags & 0x04) != 0
            let expand43 = (flags & 0x08) != 0
            let notifyBanner = (flags & 0x10) != 0
            let keepAwake = (flags & 0x20) != 0
            var canExpand43 = false
            var canRotate = false
            if let obj = try? JSONSerialization.jsonObject(with: payload, options: []) as? [String: Any] {
                canExpand43 = (obj["canExpand43"] as? Bool) ?? false
                canRotate = (obj["canRotate"] as? Bool) ?? false
            }
            delegate?.mirrorConnectionDidReceiveServerStatus(
                audioEnabled: audio,
                controlEnabled: control,
                accessibilityReady: acc,
                expand43: expand43,
                canExpand43: canExpand43,
                canRotate: canRotate,
                keepAwake: keepAwake,
                notifyBanner: notifyBanner
            )

        case MirrorProtocol.typeNotificationBanner:
            if let obj = try? JSONSerialization.jsonObject(with: payload, options: []) as? [String: Any] {
                let app = (obj["app"] as? String) ?? "Notification"
                let title = (obj["title"] as? String) ?? ""
                let text = (obj["text"] as? String) ?? ""
                delegate?.mirrorConnectionDidReceiveNotificationBanner(appName: app, title: title, text: text)
            }

        case MirrorProtocol.typePing:
            let pong = MirrorProtocol.encodePacket(
                type: MirrorProtocol.typePong,
                flags: 0,
                timestampUs: timestampUs,
                payload: payload
            )
            sendRaw(pong)

        default:
            break
        }
    }

    private func handleDisconnect(message: String?) {
        if isStopped { return }
        isStopped = true
        connection?.cancel()
        connection = nil
        DispatchQueue.main.async {
            self.delegate?.mirrorConnectionDidDisconnect(errorMessage: message)
        }
    }
}
