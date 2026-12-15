// Renders the test clip shown in the app's preview: app/src/main/res/raw/test_clip.mp4
//
//   swift tools/make-test-clip.swift app/src/main/res/raw/test_clip.mp4
//
// 24 s, 480x270, 30 fps, H.264, no sound. Scenes:
//    0- 4  colour gradient drifting           smooth following
//    4- 7  fade to black, hold                LEDs go fully off
//    7-11  bright spot orbiting the edges     each LED follows its own edge
//   11-14  hard cuts red, green, blue, white  speed
//   14-18  dim night scene                    stays almost dark
//   18-21  each side its own colour, turning  layout and direction
//   21-24  blue scene with white subtitles    subtitle filter

import AVFoundation
import CoreGraphics
import Foundation

let W = 480, H = 270, FPS = 30, SECONDS = 24

func hsv(_ h: Double, _ s: Double, _ v: Double) -> (Double, Double, Double) {
    let h6 = (h - floor(h)) * 6, i = Int(h6), f = h6 - Double(i)
    let p = v * (1 - s), q = v * (1 - s * f), t = v * (1 - s * (1 - f))
    switch i % 6 {
    case 0: return (v, t, p)
    case 1: return (q, v, p)
    case 2: return (p, v, t)
    case 3: return (p, q, v)
    case 4: return (t, p, v)
    default: return (v, p, q)
    }
}

func fill(_ c: CGContext, _ rgb: (Double, Double, Double), _ r: CGRect) {
    c.setFillColor(red: rgb.0, green: rgb.1, blue: rgb.2, alpha: 1)
    c.fill(r)
}

func gradient(_ c: CGContext, _ a: (Double, Double, Double), _ b: (Double, Double, Double), scale: Double = 1) {
    let space = CGColorSpaceCreateDeviceRGB()
    let colours = [
        CGColor(red: a.0 * scale, green: a.1 * scale, blue: a.2 * scale, alpha: 1),
        CGColor(red: b.0 * scale, green: b.1 * scale, blue: b.2 * scale, alpha: 1),
    ] as CFArray
    let g = CGGradient(colorsSpace: space, colors: colours, locations: [0, 1])!
    c.drawLinearGradient(g, start: .zero, end: CGPoint(x: W, y: H), options: [])
}

func draw(_ c: CGContext, _ t: Double) {
    let all = CGRect(x: 0, y: 0, width: W, height: H)
    fill(c, (0, 0, 0), all)
    switch t {
    case ..<4:
        gradient(c, hsv(t / 8, 0.9, 1), hsv(t / 8 + 0.35, 0.9, 1))
    case ..<7:
        let k = max(0, 1 - (t - 4) / 2)
        gradient(c, hsv(0.5, 0.9, 1), hsv(0.85, 0.9, 1), scale: k)
    case ..<11:
        // A spot running round the frame, one lap per 2 s.
        let p = (t - 7) / 2, per = Double(2 * (W + H))
        var d = (p - floor(p)) * per
        var x = 0.0, y = 0.0
        if d < Double(W) { x = d; y = Double(H) } else {
            d -= Double(W)
            if d < Double(H) { x = Double(W); y = Double(H) - d } else {
                d -= Double(H)
                if d < Double(W) { x = Double(W) - d; y = 0 } else { d -= Double(W); x = 0; y = d }
            }
        }
        let rgb = hsv(p / 3, 1, 1)
        c.setFillColor(red: rgb.0, green: rgb.1, blue: rgb.2, alpha: 1)
        c.fillEllipse(in: CGRect(x: x - 60, y: y - 60, width: 120, height: 120))
    case ..<14:
        let cuts: [(Double, Double, Double)] = [(1, 0, 0), (0, 1, 0), (0, 0, 1), (1, 1, 1)]
        fill(c, cuts[min(3, Int((t - 11) / 0.75))], all)
    case ..<18:
        // Night: dark blue sky, a dim moon, nearly black ground.
        fill(c, (0.03, 0.04, 0.08), all)
        fill(c, (0.02, 0.02, 0.02), CGRect(x: 0, y: 0, width: W, height: 70))
        c.setFillColor(red: 0.25, green: 0.25, blue: 0.22, alpha: 1)
        c.fillEllipse(in: CGRect(x: 330 + (t - 14) * 8, y: 170, width: 36, height: 36))
    case ..<21:
        // Left red, top green, right blue, bottom yellow, turning a quarter each second.
        let sides: [(Double, Double, Double)] = [(1, 0, 0), (0, 1, 0), (0, 0.3, 1), (1, 0.8, 0)]
        let k = Int(t - 18)
        let band = 80.0
        fill(c, sides[(0 + k) % 4], CGRect(x: 0, y: 0, width: band, height: Double(H)))
        fill(c, sides[(1 + k) % 4], CGRect(x: 0, y: Double(H) - band, width: Double(W), height: band))
        fill(c, sides[(2 + k) % 4], CGRect(x: Double(W) - band, y: 0, width: band, height: Double(H)))
        fill(c, sides[(3 + k) % 4], CGRect(x: 0, y: 0, width: Double(W), height: band))
    default:
        gradient(c, (0.05, 0.2, 0.55), (0.1, 0.45, 0.7))
        // Two lines of "subtitle" blocks near the bottom middle.
        c.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
        var x = 150.0
        for w in [30.0, 44, 18, 52, 26, 36] { c.fill(CGRect(x: x, y: 34, width: w, height: 11)); x += w + 8 }
        x = 175
        for w in [40.0, 22, 48, 28] { c.fill(CGRect(x: x, y: 16, width: w, height: 11)); x += w + 8 }
    }
}

let out = URL(fileURLWithPath: CommandLine.arguments[1])
try? FileManager.default.removeItem(at: out)
let writer = try! AVAssetWriter(outputURL: out, fileType: .mp4)
let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
    AVVideoCodecKey: AVVideoCodecType.h264,
    AVVideoWidthKey: W, AVVideoHeightKey: H,
    AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: 600_000, AVVideoProfileLevelKey: AVVideoProfileLevelH264MainAutoLevel],
])
let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
    kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32ARGB,
    kCVPixelBufferWidthKey as String: W, kCVPixelBufferHeightKey as String: H,
])
writer.add(input)
writer.startWriting()
writer.startSession(atSourceTime: .zero)

for frame in 0..<(FPS * SECONDS) {
    while !input.isReadyForMoreMediaData { usleep(1000) }
    var pb: CVPixelBuffer?
    CVPixelBufferPoolCreatePixelBuffer(nil, adaptor.pixelBufferPool!, &pb)
    let buffer = pb!
    CVPixelBufferLockBaseAddress(buffer, [])
    let ctx = CGContext(
        data: CVPixelBufferGetBaseAddress(buffer), width: W, height: H, bitsPerComponent: 8,
        bytesPerRow: CVPixelBufferGetBytesPerRow(buffer), space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue)!
    draw(ctx, Double(frame) / Double(FPS))
    CVPixelBufferUnlockBaseAddress(buffer, [])
    adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(frame), timescale: CMTimeScale(FPS)))
}
input.markAsFinished()
let done = DispatchSemaphore(value: 0)
writer.finishWriting { done.signal() }
done.wait()
print(writer.status == .completed ? "wrote \(out.path)" : "failed: \(String(describing: writer.error))")
