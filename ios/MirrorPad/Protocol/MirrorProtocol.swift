import Foundation

enum MirrorProtocol {
    static let magic0: UInt8 = 0x4D // 'M'
    static let magic1: UInt8 = 0x50 // 'P'
    static let headerSize = 16

    static let tcpPort: UInt16 = 7878
    static let discoveryUdpPort: UInt16 = 7879
    static let webPort: UInt16 = 8090
    static let mdnsServiceType = "_mirrorpad._tcp."

    // Server -> Client
    static let typeVideoConfig: UInt8 = 0x01
    static let typeVideoFrame: UInt8 = 0x02
    static let typeAudioConfig: UInt8 = 0x03
    static let typeAudioFrame: UInt8 = 0x04
    static let typeServerStatus: UInt8 = 0x05
    static let typePing: UInt8 = 0x06
    static let typeNotificationBanner: UInt8 = 0x07

    // Client -> Server
    static let typeTouchEvent: UInt8 = 0x10
    static let typeNavAction: UInt8 = 0x11
    static let typeSetAudioStream: UInt8 = 0x12
    static let typePong: UInt8 = 0x14
    static let typeSetExpand43: UInt8 = 0x15
    static let typeSetKeepAwake: UInt8 = 0x16

    static let flagKeyframe: UInt8 = 0x01

    enum TouchAction: UInt8 {
        case down = 0
        case move = 1
        case up = 2
        case cancel = 3
    }

    enum NavAction: UInt8 {
        case back = 0
        case home = 1
        case recents = 2
        case notifications = 3
        case volUp = 4
        case volDown = 5
        case powerMenu = 6
        case rotate = 7
    }

    struct Packet {
        let type: UInt8
        let flags: UInt8
        let timestampUs: Int64
        let payload: Data
    }

    static func encodePacket(type: UInt8, flags: UInt8, timestampUs: Int64, payload: Data) -> Data {
        var out = Data(capacity: headerSize + payload.count)
        out.append(magic0)
        out.append(magic1)
        out.append(type)
        out.append(flags)
        appendUInt64BE(UInt64(bitPattern: timestampUs), to: &out)
        appendUInt32BE(UInt32(payload.count), to: &out)
        if !payload.isEmpty {
            out.append(payload)
        }
        return out
    }

    static func buildTouchPayload(pointerId: UInt8 = 0, xNorm: Float, yNorm: Float) -> Data {
        var out = Data(capacity: 9)
        out.append(pointerId)
        appendUInt32BE(xNorm.bitPattern, to: &out)
        appendUInt32BE(yNorm.bitPattern, to: &out)
        return out
    }

    static func readUInt16BE(_ data: Data, offset: Int) -> UInt16 {
        let b0 = UInt16(data[data.startIndex + offset])
        let b1 = UInt16(data[data.startIndex + offset + 1])
        return (b0 << 8) | b1
    }

    static func readUInt32BE(_ data: Data, offset: Int) -> UInt32 {
        let i = data.startIndex + offset
        let b0 = UInt32(data[i])
        let b1 = UInt32(data[i + 1])
        let b2 = UInt32(data[i + 2])
        let b3 = UInt32(data[i + 3])
        return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3
    }

    static func readUInt64BE(_ data: Data, offset: Int) -> UInt64 {
        let hi = UInt64(readUInt32BE(data, offset: offset))
        let lo = UInt64(readUInt32BE(data, offset: offset + 4))
        return (hi << 32) | lo
    }

    private static func appendUInt32BE(_ value: UInt32, to data: inout Data) {
        data.append(UInt8((value >> 24) & 0xFF))
        data.append(UInt8((value >> 16) & 0xFF))
        data.append(UInt8((value >> 8) & 0xFF))
        data.append(UInt8(value & 0xFF))
    }

    private static func appendUInt64BE(_ value: UInt64, to data: inout Data) {
        appendUInt32BE(UInt32((value >> 32) & 0xFFFFFFFF), to: &data)
        appendUInt32BE(UInt32(value & 0xFFFFFFFF), to: &data)
    }
}
