import UIKit
import AVFoundation
import CoreMedia

final class H264VideoDecoderView: UIView {

    override class var layerClass: AnyClass {
        return AVSampleBufferDisplayLayer.self
    }

    var displayLayer: AVSampleBufferDisplayLayer {
        return layer as! AVSampleBufferDisplayLayer
    }

    var onFrameRendered: ((Int) -> Void)?
    var onDecoderError: ((String) -> Void)?

    private(set) var videoSize: CGSize = CGSize(width: 9, height: 16)
    var isAspectFill: Bool = false {
        didSet {
            displayLayer.videoGravity = isAspectFill ? .resizeAspectFill : .resizeAspect
        }
    }

    private var formatDescription: CMVideoFormatDescription?
    private let decodeQueue = DispatchQueue(label: "com.mirrorpad.h264")
    private var spsData: Data?
    private var ppsData: Data?
    private var baseTimestampUs: Int64?
    private var frameCount: Int = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        commonInit()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        commonInit()
    }

    private func commonInit() {
        backgroundColor = UIColor.black
        displayLayer.videoGravity = .resizeAspect
        displayLayer.backgroundColor = UIColor.black.cgColor
        isMultipleTouchEnabled = false
        setupTimebase()
    }

    private func setupTimebase() {
        var timebase: CMTimebase?
        let status = CMTimebaseCreateWithMasterClock(
            allocator: kCFAllocatorDefault,
            masterClock: CMClockGetHostTimeClock(),
            timebaseOut: &timebase
        )
        if status == noErr, let tb = timebase {
            CMTimebaseSetTime(tb, time: CMTime.zero)
            CMTimebaseSetRate(tb, rate: 1.0)
            displayLayer.controlTimebase = tb
        }
    }

    func updateConfig(width: Int, height: Int, sps: Data, pps: Data) {
        let newSize = CGSize(width: max(1, width), height: max(1, height))
        DispatchQueue.main.async {
            self.videoSize = newSize
        }
        decodeQueue.async { [weak self] in
            guard let self = self else { return }
            self.spsData = sps
            self.ppsData = pps
            self.rebuildFormatDescription(sps: sps, pps: pps)
        }
    }

    func enqueueAnnexBFrame(_ annexB: Data, timestampUs: Int64) {
        decodeQueue.async { [weak self] in
            guard let self = self else { return }
            let nalus = self.splitAnnexBNalus(annexB)
            guard !nalus.isEmpty else { return }

            var videoNalus: [Data] = []
            var inlineSps: Data?
            var inlinePps: Data?

            for nalu in nalus {
                guard let firstByte = nalu.first else { continue }
                let nalType = firstByte & 0x1F
                if nalType == 7 {
                    inlineSps = nalu
                } else if nalType == 8 {
                    inlinePps = nalu
                } else {
                    videoNalus.append(nalu)
                }
            }

            if let sps = inlineSps, let pps = inlinePps {
                if self.spsData != sps || self.ppsData != pps || self.formatDescription == nil {
                    self.spsData = sps
                    self.ppsData = pps
                    self.rebuildFormatDescription(sps: sps, pps: pps)
                }
            }

            guard !videoNalus.isEmpty, let formatDesc = self.formatDescription else { return }

            var avccData = Data()
            for nalu in videoNalus {
                var lenBE = UInt32(nalu.count).bigEndian
                withUnsafeBytes(of: &lenBE) { ptr in
                    avccData.append(contentsOf: ptr)
                }
                avccData.append(nalu)
            }

            if self.baseTimestampUs == nil {
                self.baseTimestampUs = timestampUs
            }
            let relativeUs = max(0, timestampUs - (self.baseTimestampUs ?? timestampUs))
            self.submitAvccSample(avccData, formatDescription: formatDesc, timestampUs: relativeUs)
        }
    }

    func flush() {
        decodeQueue.async { [weak self] in
            self?.baseTimestampUs = nil
            self?.frameCount = 0
            DispatchQueue.main.async {
                self?.displayLayer.flushAndRemoveImage()
            }
        }
    }

    func normalizedPoint(for viewPoint: CGPoint) -> CGPoint {
        let rect = activeVideoRect()
        guard rect.width > 1 && rect.height > 1 else {
            return CGPoint(
                x: min(max(viewPoint.x / max(1, bounds.width), 0), 1),
                y: min(max(viewPoint.y / max(1, bounds.height), 0), 1)
            )
        }
        let nx = min(max((viewPoint.x - rect.minX) / rect.width, 0.0), 1.0)
        let ny = min(max((viewPoint.y - rect.minY) / rect.height, 0.0), 1.0)
        return CGPoint(x: nx, y: ny)
    }

    func activeVideoRect() -> CGRect {
        guard videoSize.width > 0 && videoSize.height > 0 && bounds.width > 0 && bounds.height > 0 else {
            return bounds
        }
        if !isAspectFill {
            return AVMakeRect(aspectRatio: videoSize, insideRect: bounds)
        } else {
            let scale = max(bounds.width / videoSize.width, bounds.height / videoSize.height)
            let rw = videoSize.width * scale
            let rh = videoSize.height * scale
            let ox = (bounds.width - rw) * 0.5
            let oy = (bounds.height - rh) * 0.5
            return CGRect(x: ox, y: oy, width: rw, height: rh)
        }
    }

    private func rebuildFormatDescription(sps: Data, pps: Data) {
        var newDesc: CMVideoFormatDescription?
        let status: OSStatus = sps.withUnsafeBytes { spsRaw in
            pps.withUnsafeBytes { ppsRaw in
                guard let spsBase = spsRaw.baseAddress,
                      let ppsBase = ppsRaw.baseAddress else {
                    return OSStatus(-1)
                }
                let spsPtr = spsBase.assumingMemoryBound(to: UInt8.self)
                let ppsPtr = ppsBase.assumingMemoryBound(to: UInt8.self)
                let pointers: [UnsafePointer<UInt8>] = [spsPtr, ppsPtr]
                let sizes: [Int] = [sps.count, pps.count]
                return pointers.withUnsafeBufferPointer { ptrBuf in
                    sizes.withUnsafeBufferPointer { sizeBuf in
                        CMVideoFormatDescriptionCreateFromH264ParameterSets(
                            allocator: kCFAllocatorDefault,
                            parameterSetCount: 2,
                            parameterSetPointers: ptrBuf.baseAddress!,
                            parameterSetSizes: sizeBuf.baseAddress!,
                            nalUnitHeaderLength: 4,
                            formatDescriptionOut: &newDesc
                        )
                    }
                }
            }
        }
        if status == noErr, let desc = newDesc {
            self.formatDescription = desc
        } else {
            DispatchQueue.main.async {
                self.onDecoderError?("FormatDesc error: \(status)")
            }
        }
    }

    private func submitAvccSample(_ avccData: Data, formatDescription: CMVideoFormatDescription, timestampUs: Int64) {
        let totalLen = avccData.count
        var blockBuffer: CMBlockBuffer?
        let createStatus = CMBlockBufferCreateWithMemoryBlock(
            allocator: kCFAllocatorDefault,
            memoryBlock: nil,
            blockLength: totalLen,
            blockAllocator: kCFAllocatorDefault,
            customBlockSource: nil,
            offsetToData: 0,
            dataLength: totalLen,
            flags: 0,
            blockBufferOut: &blockBuffer
        )
        guard createStatus == kCMBlockBufferNoErr, let bb = blockBuffer else { return }

        let copyStatus = avccData.withUnsafeBytes { rawPtr -> OSStatus in
            guard let base = rawPtr.baseAddress else { return OSStatus(-1) }
            return CMBlockBufferReplaceDataBytes(
                with: base,
                blockBuffer: bb,
                offsetIntoDestination: 0,
                dataLength: totalLen
            )
        }
        guard copyStatus == kCMBlockBufferNoErr else { return }

        var sampleBuffer: CMSampleBuffer?
        var timing = CMSampleTimingInfo(
            duration: CMTime.invalid,
            presentationTimeStamp: CMTime(value: timestampUs, timescale: 1_000_000),
            decodeTimeStamp: CMTime.invalid
        )
        var sampleSize = totalLen

        let sbStatus = CMSampleBufferCreateReady(
            allocator: kCFAllocatorDefault,
            dataBuffer: bb,
            formatDescription: formatDescription,
            sampleCount: 1,
            sampleTimingEntryCount: 1,
            sampleTimingArray: &timing,
            sampleSizeEntryCount: 1,
            sampleSizeArray: &sampleSize,
            sampleBufferOut: &sampleBuffer
        )
        guard sbStatus == noErr, let sb = sampleBuffer else { return }

        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sb, createIfNecessary: true) {
            let dict = unsafeBitCast(CFArrayGetValueAtIndex(attachments, 0), to: CFMutableDictionary.self)
            CFDictionarySetValue(
                dict,
                Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                Unmanaged.passUnretained(kCFBooleanTrue).toOpaque()
            )
        }

        frameCount += 1
        let currentCount = frameCount

        DispatchQueue.main.async {
            let layer = self.displayLayer
            if layer.status == .failed {
                let errMsg = layer.error?.localizedDescription ?? "Layer failed"
                layer.flush()
                self.onDecoderError?(errMsg)
            }
            if layer.isReadyForMoreMediaData {
                layer.enqueue(sb)
                self.onFrameRendered?(currentCount)
            }
        }
    }

    private func splitAnnexBNalus(_ data: Data) -> [Data] {
        var result: [Data] = []
        let count = data.count
        guard count > 3 else { return result }

        var i = 0
        var naluStart = -1
        let startIdx = data.startIndex

        while i < count - 2 {
            let b0 = data[startIdx + i]
            let b1 = data[startIdx + i + 1]
            let b2 = data[startIdx + i + 2]
            let is4 = (i + 3 < count) && b0 == 0 && b1 == 0 && b2 == 0 && data[startIdx + i + 3] == 1
            let is3 = b0 == 0 && b1 == 0 && b2 == 1

            if is4 || is3 {
                if naluStart >= 0 && i > naluStart {
                    result.append(data.subdata(in: (startIdx + naluStart)..<(startIdx + i)))
                }
                i += is4 ? 4 : 3
                naluStart = i
            } else {
                i += 1
            }
        }

        if naluStart >= 0 && naluStart < count {
            result.append(data.subdata(in: (startIdx + naluStart)..<(startIdx + count)))
        } else if naluStart == -1 && count > 0 {
            result.append(data)
        }

        return result
    }
}
