# MirrorPad Wire Protocol (TCP Port 7878)

All multi-byte integers are **Big-Endian (network byte order)**.

## Frame Packet Format
```
+----------+----------+---------------+------------------+--------------------+
| Magic    | Type     | Flags         | Timestamp (us)   | Payload Length     |
| 2 bytes  | 1 byte   | 1 byte        | 8 bytes (int64)  | 4 bytes (uint32)   |
+----------+----------+---------------+------------------+--------------------+
| Payload (Payload Length bytes)                                              |
+-----------------------------------------------------------------------------+
```
- **Magic**: `0x4D 0x50` (`"MP"`)
- **Header size**: `16 bytes`

## Packet Types

### Server (Android) -> Client (iPad/iOS)
| Type | Name | Flags | Payload |
|------|------|-------|---------|
| `0x01` | `VIDEO_CONFIG` | `0` | `width (uint16) | height (uint16) | rotation (uint8) | spsLen (uint16) | sps | ppsLen (uint16) | pps` |
| `0x02` | `VIDEO_FRAME` | `bit 0 = keyframe` | Annex-B or length-prefixed H.264 NALUs (we send raw Annex-B frame from MediaCodec) |
| `0x03` | `AUDIO_CONFIG` | `bit 0 = audioEnabled` | `sampleRate (uint32) | channels (uint8) | bitsPerSample (uint8)` |
| `0x04` | `AUDIO_FRAME` | `0` | Raw 16-bit little-endian signed PCM samples |
| `0x05` | `SERVER_STATUS` | `bit 0 = audioEnabled, bit 1 = controlEnabled, bit 2 = accessibilityReady` | UTF-8 JSON status metadata |
| `0x06` | `PING` | `0` | `8-byte timestamp` |

### Client (iPad/iOS) -> Server (Android)
| Type | Name | Flags | Payload |
|------|------|-------|---------|
| `0x10` | `TOUCH_EVENT` | `action: 0=DOWN, 1=MOVE, 2=UP, 3=CANCEL` | `pointerId (uint8) | xNorm (float32 0..1) | yNorm (float32 0..1)` |
| `0x11` | `NAV_ACTION` | `action` | `0=BACK, 1=HOME, 2=RECENTS, 3=NOTIFICATIONS, 4=VOL_UP, 5=VOL_DOWN, 6=POWER_MENU` |
| `0x12` | `SET_AUDIO_STREAM` | `0=OFF/CANCEL, 1=ON` | empty |
| `0x13` | `KEY_TEXT` | `0` | UTF-8 text (optional future / clipboard) |
| `0x14` | `PONG` | `0` | `8-byte timestamp` |

## Discovery (UDP Port 7879)
Android broadcasts JSON every 1000ms to `255.255.255.255:7879` and subnet broadcast addresses:
```json
{
  "app": "MirrorPad",
  "name": "Pixel / Android",
  "ip": "192.168.43.1",
  "ips": ["192.168.43.1", "192.168.1.42"],
  "tcpPort": 7878,
  "webPort": 8090,
  "audio": true,
  "control": true
}
```
Plus mDNS/Bonjour service `_mirrorpad._tcp.` on port `7878`.

## Embedded Web Fallback (HTTP + WebSocket on Port 8090)
- `GET /` serves single-page HTML5 Canvas + Web Audio + Touch controller compatible with iOS 12.5.8 Safari.
- `GET /ws` upgrades to WebSocket (RFC 6455):
  - Server -> Client binary frames:
    - `0x01` + JPEG image bytes
    - `0x02` + Int16 PCM audio bytes (48000 Hz, mono or stereo)
  - Server -> Client text frames: JSON status (`{"type":"status","audio":true,"control":true,"width":...,"height":...}`)
  - Client -> Server text frames: JSON commands (`{"type":"touch","action":0,"x":0.5,"y":0.5}`, `{"type":"nav","action":0}`, `{"type":"audio","enabled":false}`)
