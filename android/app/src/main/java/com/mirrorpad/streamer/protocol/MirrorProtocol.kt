package com.mirrorpad.streamer.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object MirrorProtocol {
    const val MAGIC_0: Byte = 0x4D // 'M'
    const val MAGIC_1: Byte = 0x50 // 'P'
    const val HEADER_SIZE = 16

    const val TCP_PORT = 7878
    const val DISCOVERY_UDP_PORT = 7879
    const val WEB_PORT = 8090
    const val MDNS_SERVICE_TYPE = "_mirrorpad._tcp."

    // Server -> Client
    const val TYPE_VIDEO_CONFIG: Byte = 0x01
    const val TYPE_VIDEO_FRAME: Byte = 0x02
    const val TYPE_AUDIO_CONFIG: Byte = 0x03
    const val TYPE_AUDIO_FRAME: Byte = 0x04
    const val TYPE_SERVER_STATUS: Byte = 0x05
    const val TYPE_PING: Byte = 0x06
    const val TYPE_NOTIFICATION_BANNER: Byte = 0x07

    // Client -> Server
    const val TYPE_TOUCH_EVENT: Byte = 0x10
    const val TYPE_NAV_ACTION: Byte = 0x11
    const val TYPE_SET_AUDIO_STREAM: Byte = 0x12
    const val TYPE_KEY_TEXT: Byte = 0x13
    const val TYPE_PONG: Byte = 0x14
    const val TYPE_SET_EXPAND_43: Byte = 0x15
    const val TYPE_SET_KEEP_AWAKE: Byte = 0x16

    // Video Flags
    const val FLAG_KEYFRAME: Byte = 0x01

    // Touch Actions
    const val TOUCH_DOWN = 0
    const val TOUCH_MOVE = 1
    const val TOUCH_UP = 2
    const val TOUCH_CANCEL = 3

    // Navigation Actions
    const val NAV_BACK = 0
    const val NAV_HOME = 1
    const val NAV_RECENTS = 2
    const val NAV_NOTIFICATIONS = 3
    const val NAV_VOL_UP = 4
    const val NAV_VOL_DOWN = 5
    const val NAV_POWER_MENU = 6
    const val NAV_ROTATE = 7

    data class Packet(
        val type: Byte,
        val flags: Byte,
        val timestampUs: Long,
        val payload: ByteArray
    )

    fun writePacket(
        out: DataOutputStream,
        type: Byte,
        flags: Byte,
        timestampUs: Long,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size
    ) {
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
        header.put(MAGIC_0)
        header.put(MAGIC_1)
        header.put(type)
        header.put(flags)
        header.putLong(timestampUs)
        header.putInt(length)
        out.write(header.array())
        if (length > 0) {
            out.write(payload, offset, length)
        }
        out.flush()
    }

    fun readPacket(input: DataInputStream): Packet {
        val header = ByteArray(HEADER_SIZE)
        input.readFully(header)
        if (header[0] != MAGIC_0 || header[1] != MAGIC_1) {
            throw IllegalStateException("Invalid magic bytes: ${header[0]}, ${header[1]}")
        }
        val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        buf.position(2)
        val type = buf.get()
        val flags = buf.get()
        val timestampUs = buf.getLong()
        val length = buf.getInt()
        if (length < 0 || length > 16 * 1024 * 1024) {
            throw IllegalStateException("Invalid packet length: $length")
        }
        val payload = ByteArray(length)
        if (length > 0) {
            input.readFully(payload)
        }
        return Packet(type, flags, timestampUs, payload)
    }

    fun buildVideoConfigPayload(
        width: Int,
        height: Int,
        rotation: Int,
        sps: ByteArray,
        pps: ByteArray
    ): ByteArray {
        val buf = ByteBuffer.allocate(9 + sps.size + pps.size).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(width.toShort())
        buf.putShort(height.toShort())
        buf.put(rotation.toByte())
        buf.putShort(sps.size.toShort())
        buf.put(sps)
        buf.putShort(pps.size.toShort())
        buf.put(pps)
        return buf.array()
    }

    fun buildAudioConfigPayload(sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val buf = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(sampleRate)
        buf.put(channels.toByte())
        buf.put(bitsPerSample.toByte())
        return buf.array()
    }
}
