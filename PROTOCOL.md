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
| `0x02` | `VIDEO_FRAME` | `bit 0 = keyframe` | Annex-B H.264 NALUs |
| `0x03` | `AUDIO_CONFIG` | `bit 0 = audioEnabled` | `sampleRate (uint32) | channels (uint8) | bitsPerSample (uint8)` |
| `0x04` | `AUDIO_FRAME` | `0` | Raw 16-bit little-endian signed PCM samples |
| `0x05` | `SERVER_STATUS` | `bit 0=audio, bit 1=control, bit 2=acc, bit 3=expand43, bit 4=notifyBanner, bit 5=keepAwake` | UTF-8 JSON status metadata |
| `0x06` | `PING` | `0` | `8-byte timestamp` |
| `0x07` | `NOTIFICATION_BANNER` | `0` | UTF-8 JSON `{"app":"...","title":"...","text":"..."}` |

### Client (iPad/iOS) -> Server (Android)
| Type | Name | Flags | Payload |
|------|------|-------|---------|
| `0x10` | `TOUCH_EVENT` | `action: 0=DOWN, 1=MOVE, 2=UP, 3=CANCEL` | `pointerId (uint8) | xNorm (float32 0..1) | yNorm (float32 0..1)` |
| `0x11` | `NAV_ACTION` | `action` | `0=BACK, 1=HOME, 2=RECENTS, 3=NOTIFICATIONS, 4=VOL_UP, 5=VOL_DOWN, 6=POWER_MENU, 7=ROTATE_PHONE` |
| `0x12` | `SET_AUDIO_STREAM` | `0=OFF/CANCEL, 1=ON` | empty |
| `0x13` | `KEY_TEXT` | `0` | UTF-8 text |
| `0x14` | `PONG` | `0` | `8-byte timestamp` |
| `0x15` | `SET_EXPAND_43` | `0=OFF, 1=ON` | empty |
| `0x16` | `SET_KEEP_AWAKE` | `0=OFF, 1=ON` | empty |
