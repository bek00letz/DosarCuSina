// Frames the App Store screenshots with their captions, at App Store Connect's exact pixel sizes,
// and Google Play's at the size Play asks for.
//
//   swift marketing/frame-screenshots.swift <screenshots folder> <output folder> [--only 01-binder,04-capture]
//                                           [--store app-store|google-play]
//
// <screenshots folder> is what scripts/app-store-screenshots.sh wrote: a folder per device with
// "<order>-<scene>-<light|dark>.png". Each light picture becomes a framed picture of the same size
// (the size App Store Connect asks for that device), in <output folder>/<device>/<order>-<scene>.png,
// ready to upload in that order. The captions are text, in marketing/app-store/captions.json, never
// in a picture: regenerating is this one command.
//
// The style is the owner's choice (docs/DECISIONS.md): a light background, the caption above in SF Pro
// (the system font) with a real type scale and tight tracking, and the device in a thin bezel running
// off the bottom edge.
//
// For Google Play (--store google-play), the pictures come from scripts/play-screenshots.sh, taken on
// an Android emulator. Play takes at most a 16:9 picture, longer phones' screens included, so each
// becomes a 9:16 picture as wide as the screen, in the same style, with an Android phone's rounder
// corners. Its captions are the App Store's, except where Android says something else: those are in
// marketing/google-play/captions-differ.json, each with why.
import AppKit
import CoreText
import Foundation
import ImageIO
import UniformTypeIdentifiers

struct Caption: Decodable {
    let title: String
    let subtitle: String?
}

/// sRGB from a hex number.
func color(_ hex: UInt32, alpha: CGFloat = 1) -> CGColor {
    CGColor(srgbRed: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: alpha)
}

/// What each store asks for.
struct Store {
    /// The canvas for a screen of `size`: nil keeps the screen's own size (App Store Connect asks
    /// for each device's own pixels).
    let canvas: (CGSize) -> CGSize?
    /// A phone screen's corner radius as a share of its width.
    let phoneCorner: CGFloat
    /// The file of captions that differ from the App Store's, beside this script; nil for none.
    let differ: String?

    static let appStore = Store(canvas: { _ in nil }, phoneCorner: 0.125, differ: nil)
    /// 9:16, as wide as the screen: Play refuses a picture longer than twice its width.
    static let googlePlay = Store(canvas: { CGSize(width: $0.width, height: ($0.width * 16 / 9).rounded()) },
                                  phoneCorner: 0.085, differ: "google-play/captions-differ.json")
    static let byName = ["app-store": appStore, "google-play": googlePlay]
}

struct Style {
    let name: String
    /// The background's top and bottom colours.
    let background: (CGColor, CGColor)
    let title: CGColor
    let subtitle: CGColor
    /// The device's width as a share of the canvas's.
    let deviceWidth: CGFloat
    /// Whether the device has a bezel around its screen.
    let bezel: Bool
    /// Whether the device runs off the bottom edge (else it stands whole, centred under the caption).
    let bleedsOffBottom: Bool

    /// Light, the caption above, a thin bezel running off the bottom.
    static let light = Style(name: "light", background: (color(0xF7F8FB), color(0xE4E9F2)), title: color(0x0B1220), subtitle: color(0x4A5568),
                             deviceWidth: 0.80, bezel: true, bleedsOffBottom: true)
}

func loadImage(_ url: URL) -> CGImage? {
    guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
    return CGImageSourceCreateImageAtIndex(source, 0, nil)
}

func writePNG(_ image: CGImage, to url: URL) throws {
    try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    guard let destination = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil) else {
        throw CocoaError(.fileWriteUnknown)
    }
    CGImageDestinationAddImage(destination, image, nil)
    guard CGImageDestinationFinalize(destination) else { throw CocoaError(.fileWriteUnknown) }
}

/// A caption's lines, laid out centred in `width`; returns the height they take.
func drawText(_ string: String, size: CGFloat, weight: NSFont.Weight, color: CGColor, tracking: CGFloat,
              lineHeight: CGFloat, in context: CGContext, top: CGFloat, left: CGFloat, width: CGFloat, canvasHeight: CGFloat,
              draws: Bool = true) -> CGFloat {
    let paragraph = NSMutableParagraphStyle()
    paragraph.alignment = .center
    paragraph.lineBreakMode = .byWordWrapping
    paragraph.minimumLineHeight = size * lineHeight
    paragraph.maximumLineHeight = size * lineHeight
    // No widow: the last two words stay together; nor a word cut at its hyphen („ce-ți”, „într-un”).
    var text = string.replacingOccurrences(of: "-", with: "\u{2011}")
    if let last = text.range(of: " ", options: .backwards) { text.replaceSubrange(last, with: "\u{00A0}") }
    let attributed = NSAttributedString(string: text, attributes: [
        .font: NSFont.systemFont(ofSize: size, weight: weight),
        .foregroundColor: NSColor(cgColor: color) ?? .black,
        .kern: size * tracking,
        .paragraphStyle: paragraph,
    ])
    let framesetter = CTFramesetterCreateWithAttributedString(attributed)
    let fit = CTFramesetterSuggestFrameSizeWithConstraints(framesetter, CFRange(), nil, CGSize(width: width, height: .greatestFiniteMagnitude), nil)
    let height = ceil(fit.height)
    guard draws else { return height }
    let path = CGPath(rect: CGRect(x: left, y: canvasHeight - top - height, width: width, height: height), transform: nil)
    let frame = CTFramesetterCreateFrame(framesetter, CFRange(), path, nil)
    CTFrameDraw(frame, context)
    return height
}

func frame(_ screen: CGImage, caption: Caption, style: Style, store: Store) -> CGImage? {
    let screenPixels = CGSize(width: screen.width, height: screen.height)
    let canvas = store.canvas(screenPixels) ?? screenPixels
    let width = canvas.width, height = canvas.height
    let isPad = screenPixels.width / screenPixels.height > 0.6
    guard let context = CGContext(data: nil, width: Int(width), height: Int(height), bitsPerComponent: 8, bytesPerRow: 0,
                                  space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
    // Background: a quiet vertical gradient.
    let gradient = CGGradient(colorsSpace: CGColorSpace(name: CGColorSpace.sRGB), colors: [style.background.0, style.background.1] as CFArray, locations: [0, 1])!
    context.drawLinearGradient(gradient, start: CGPoint(x: 0, y: height), end: CGPoint(x: 0, y: 0), options: [])

    // The caption: one type scale for every size, from the canvas's width.
    let unit = isPad ? width / 1.55 : width
    // Every caption gets the room of two title lines and a subtitle, and sits in the middle of it,
    // so the device stands at the same height on every screenshot of the set.
    let margin = width * 0.08
    let textWidth = width - margin * 2
    let titleSize = (unit * 0.074).rounded()
    let subtitleSize = (unit * 0.040).rounded()
    let gap = subtitleSize * 0.55
    func captionHeight(draws: Bool, top: CGFloat) -> CGFloat {
        var used = drawText(caption.title, size: titleSize, weight: .bold, color: style.title, tracking: -0.008, lineHeight: 1.08,
                            in: context, top: top, left: margin, width: textWidth, canvasHeight: height, draws: draws)
        if let subtitle = caption.subtitle {
            used += gap
            used += drawText(subtitle, size: subtitleSize, weight: .regular, color: style.subtitle, tracking: 0, lineHeight: 1.2,
                             in: context, top: top + used, left: margin, width: textWidth, canvasHeight: height, draws: draws)
        }
        return used
    }
    let captionTop = height * (isPad ? 0.055 : 0.065)
    let room = ceil(titleSize * 1.08 * 2) + gap + ceil(subtitleSize * 1.2)
    let used = captionHeight(draws: false, top: 0)
    _ = captionHeight(draws: true, top: captionTop + max(0, (room - used) / 2))
    let top = captionTop + max(room, used) + height * 0.04

    // The device: the screen, its corners concentric with the bezel's.
    let deviceWidth = width * style.deviceWidth
    let scale = deviceWidth / screenPixels.width
    let screenSize = CGSize(width: screenPixels.width * scale, height: screenPixels.height * scale)
    let screenRadius = (isPad ? 0.026 : store.phoneCorner) * screenSize.width
    let bezelWidth = style.bezel ? screenSize.width * (isPad ? 0.022 : 0.032) : 0
    let outer = CGSize(width: screenSize.width + bezelWidth * 2, height: screenSize.height + bezelWidth * 2)
    let available = height - top
    let deviceTop = top
    var fit: CGFloat = 1
    if !style.bleedsOffBottom, outer.height > available - height * 0.04 { fit = (available - height * 0.04) / outer.height }
    let outerRect = CGRect(x: (width - outer.width * fit) / 2, y: height - deviceTop - outer.height * fit, width: outer.width * fit, height: outer.height * fit)
    let screenRect = outerRect.insetBy(dx: bezelWidth * fit, dy: bezelWidth * fit)

    // A soft, layered shadow under the device.
    context.saveGState()
    context.setShadow(offset: CGSize(width: 0, height: -width * 0.012), blur: width * 0.05, color: color(0x000000, alpha: 0.28))
    let outerPath = CGPath(roundedRect: outerRect, cornerWidth: screenRadius * fit + bezelWidth * fit, cornerHeight: screenRadius * fit + bezelWidth * fit, transform: nil)
    context.addPath(outerPath)
    context.setFillColor(style.bezel ? color(0x101114) : color(0xFFFFFF))
    context.fillPath()
    context.restoreGState()
    if style.bezel {
        // A hairline on the bezel's edge, as light catches the frame.
        context.addPath(CGPath(roundedRect: outerRect.insetBy(dx: 1.5, dy: 1.5), cornerWidth: screenRadius * fit + bezelWidth * fit - 1.5,
                               cornerHeight: screenRadius * fit + bezelWidth * fit - 1.5, transform: nil))
        context.setStrokeColor(color(0x5A5F6B, alpha: 0.9))
        context.setLineWidth(3)
        context.strokePath()
    }
    context.saveGState()
    context.addPath(CGPath(roundedRect: screenRect, cornerWidth: screenRadius * fit, cornerHeight: screenRadius * fit, transform: nil))
    context.clip()
    context.interpolationQuality = .high
    context.draw(screen, in: screenRect)
    context.restoreGState()
    return context.makeImage()
}

// MARK: Main

var arguments = Array(CommandLine.arguments.dropFirst())
/// The value after option `name`, taken out of the arguments.
func option(_ name: String) -> String? {
    guard let index = arguments.firstIndex(of: name), arguments.indices.contains(index + 1) else { return nil }
    defer { arguments.removeSubrange(index...index + 1) }
    return arguments[index + 1]
}
let only = option("--only").map { Set($0.split(separator: ",").map(String.init)) }
let storeName = option("--store") ?? "app-store"
guard arguments.count >= 2, let store = Store.byName[storeName] else {
    FileHandle.standardError.write(Data("Usage: swift marketing/frame-screenshots.swift <screenshots folder> <output folder> [--only 01-binder,…] [--store app-store|google-play]\n".utf8))
    exit(2)
}
let input = URL(fileURLWithPath: arguments[0]), output = URL(fileURLWithPath: arguments[1])
let marketing = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
func readCaptions(in file: String) throws -> [String: Caption] {
    try JSONDecoder().decode([String: [String: Caption]].self, from: Data(contentsOf: marketing.appending(path: file)))["ro"] ?? [:]
}
var captions = try readCaptions(in: "app-store/captions.json")
if let differ = store.differ {
    // Only scenes the App Store has: a caption of Play's own for a scene that doesn't exist is a mistake.
    for (scene, caption) in try readCaptions(in: differ) {
        guard captions[scene] != nil else {
            FileHandle.standardError.write(Data("\(differ) names \(scene), which has no App Store caption.\n".utf8))
            exit(1)
        }
        captions[scene] = caption
    }
}

let files = FileManager.default
var written = 0
for device in try files.contentsOfDirectory(at: input, includingPropertiesForKeys: [.isDirectoryKey]).sorted(by: { $0.path < $1.path })
where (try? device.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true {
    for file in try files.contentsOfDirectory(at: device, includingPropertiesForKeys: nil).sorted(by: { $0.path < $1.path })
    where file.pathExtension == "png" && file.deletingPathExtension().lastPathComponent.hasSuffix("-light") {
        let scene = file.deletingPathExtension().lastPathComponent.split(separator: "-").prefix(2).joined(separator: "-")
        guard only?.contains(scene) ?? true else { continue }
        guard let caption = captions[scene] else { print("No caption for \(scene); left out."); continue }
        guard let screen = loadImage(file) else { print("Can't read \(file.path)."); continue }
        guard let framed = frame(screen, caption: caption, style: .light, store: store) else { continue }
        try writePNG(framed, to: output.appending(path: "\(device.lastPathComponent)/\(scene).png"))
        written += 1
    }
}
print("Framed \(written) screenshots into \(output.path)")
