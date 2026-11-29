import Foundation
import AudioToolbox
import AVFoundation

final class PCMAudioPlayer {

    private var audioQueue: AudioQueueRef?
    private var buffers: [AudioQueueBufferRef] = []
    private let bufferSizeBytes: UInt32 = 15360 // 80ms max chunk @ 48kHz stereo 16-bit
    private let bufferCount = 6

    private let lock = NSLock()
    private var pendingData = Data()
    private var isStarted = false
    private var isMuted = false
    private var configuredRate: Double = 48000
    private var configuredChannels: UInt32 = 2

    func configure(sampleRate: Int, channels: Int, bitsPerSample: Int) {
        let sr = Double(max(8000, sampleRate))
        let ch = UInt32(max(1, channels))
        if isStarted && sr == configuredRate && ch == configuredChannels {
            return
        }
        stop()
        configuredRate = sr
        configuredChannels = ch
        start(sampleRate: sr, channels: ch, bitsPerSample: UInt32(max(8, bitsPerSample)))
    }

    func setMuted(_ muted: Bool) {
        lock.lock()
        isMuted = muted
        if muted {
            pendingData.removeAll(keepingCapacity: true)
        }
        lock.unlock()
    }

    func enqueuePCM(_ data: Data) {
        lock.lock()
        if !isStarted || isMuted {
            lock.unlock()
            return
        }
        // Keep max ~160ms buffered to prevent drift
        let maxBuffered = 3840 * 8
        if pendingData.count > maxBuffered {
            pendingData.removeFirst(pendingData.count - 3840 * 2)
        }
        pendingData.append(data)
        lock.unlock()
    }

    func stop() {
        lock.lock()
        let q = audioQueue
        audioQueue = nil
        isStarted = false
        pendingData.removeAll(keepingCapacity: false)
        buffers.removeAll()
        lock.unlock()

        if let queue = q {
            AudioQueueStop(queue, true)
            AudioQueueDispose(queue, true)
        }
    }

    private func start(sampleRate: Double, channels: UInt32, bitsPerSample: UInt32) {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .default, options: [])
            try session.setPreferredIOBufferDuration(0.02)
            try session.setActive(true)
        } catch {
        }

        let bytesPerFrame = (bitsPerSample / 8) * channels
        var format = AudioStreamBasicDescription(
            mSampleRate: sampleRate,
            mFormatID: kAudioFormatLinearPCM,
            mFormatFlags: kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked,
            mBytesPerPacket: bytesPerFrame,
            mFramesPerPacket: 1,
            mBytesPerFrame: bytesPerFrame,
            mChannelsPerFrame: channels,
            mBitsPerChannel: bitsPerSample,
            mReserved: 0
        )

        var newQueue: AudioQueueRef?
        let userData = Unmanaged.passUnretained(self).toOpaque()
        let status = AudioQueueNewOutput(
            &format,
            PCMAudioPlayer.outputCallback,
            userData,
            nil,
            nil,
            0,
            &newQueue
        )

        guard status == noErr, let queue = newQueue else { return }

        lock.lock()
        audioQueue = queue
        isStarted = true
        lock.unlock()

        let chunkSize: UInt32 = 3840 // 20ms @ 48kHz stereo 16-bit
        for _ in 0..<bufferCount {
            var buf: AudioQueueBufferRef?
            if AudioQueueAllocateBuffer(queue, max(chunkSize, bufferSizeBytes), &buf) == noErr,
               let b = buf {
                buffers.append(b)
                fillAndEnqueue(queue: queue, buffer: b, preferredSize: chunkSize)
            }
        }

        AudioQueueStart(queue, nil)
    }

    private func fillAndEnqueue(queue: AudioQueueRef, buffer: AudioQueueBufferRef, preferredSize: UInt32 = 3840) {
        lock.lock()
        if !isStarted {
            lock.unlock()
            return
        }

        let size = Int(preferredSize)
        if !isMuted && pendingData.count >= size {
            let slice = pendingData.prefix(size)
            pendingData.removeFirst(size)
            lock.unlock()

            slice.withUnsafeBytes { rawPtr in
                if let src = rawPtr.baseAddress {
                    memcpy(buffer.pointee.mAudioData, src, size)
                }
            }
            buffer.pointee.mAudioDataByteSize = UInt32(size)
        } else {
            lock.unlock()
            memset(buffer.pointee.mAudioData, 0, size)
            buffer.pointee.mAudioDataByteSize = UInt32(size)
        }

        AudioQueueEnqueueBuffer(queue, buffer, 0, nil)
    }

    private static let outputCallback: AudioQueueOutputCallback = { userData, queue, buffer in
        guard let userData = userData else { return }
        let player = Unmanaged<PCMAudioPlayer>.fromOpaque(userData).takeUnretainedValue()
        player.fillAndEnqueue(queue: queue, buffer: buffer)
    }

    deinit {
        stop()
    }
}
