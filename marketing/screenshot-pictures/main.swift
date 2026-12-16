// Draws what Google Play's screenshots show that the household's data can't say, with the iPhone
// app's own drawing (compiled beside this file by scripts/screenshot-pictures.sh), so both stores
// show the same pictures and nothing is drawn twice:
//   pawpaw.jpg    PawPaw's photo (ios/DosarCuSina/Services/Screenshots/ScreenshotPictures.swift);
//   passport.jpg  the specimen passport page, with the household's own dates (its section's issue
//                 and expiry days, counted from today), so the page says what the binder says;
//   invoice.pdf   the practice invoice (ios/DosarCuSina/Views/Onboarding/SampleInvoice.swift) in the
//                 household's names, which the capture scene reads, dated today.
//
//   <program> <household.json> <output folder>
import CoreGraphics
import Foundation

/// The app's one bitmap canvas, as `ImageScaling.canvas` makes it (ios/DosarCuSina/Services/Documents/
/// ImageScaling.swift), for the drawings that call it: an sRGB picture, on white when asked.
enum ImageScaling {
    static func canvas(width: Int, height: Int, onWhite: Bool) -> CGContext? {
        guard width > 0, height > 0, let colorSpace = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                      space: colorSpace, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        if onWhite {
            context.setFillColor(CGColor(gray: 1, alpha: 1))
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
        return context
    }
}

func fail(_ message: String) -> Never {
    FileHandle.standardError.write(Data((message + "\n").utf8))
    exit(1)
}

let arguments = CommandLine.arguments.dropFirst()
guard arguments.count == 2, let householdPath = arguments.first, let outputPath = arguments.last else {
    fail("Usage: <program> <household.json> <output folder>")
}
let output = URL(fileURLWithPath: outputPath, isDirectory: true)
try FileManager.default.createDirectory(at: output, withIntermediateDirectories: true)

// The household's sections, and the passport's: its issue and expiry days, from today.
guard let household = try JSONSerialization.jsonObject(with: Data(contentsOf: URL(fileURLWithPath: householdPath))) as? [String: Any],
      let steps = household["steps"] as? [[String: Any]] else { fail("\(householdPath) isn't a household.") }
let sections: [[String: Any]] = steps.compactMap { $0["section"] as? [String: Any] }
let passportValues: [String: [String: Any]]? = sections
    .compactMap { $0["values"] as? [String: [String: Any]] }
    .first { values in (values["document.type"]?["value"] as? String) == "documentType.passport" }
func days(_ key: String) -> Int {
    guard let value = passportValues?[key], value["type"] as? String == "dayFromToday", let days = value["days"] as? Int else {
        fail("The household's passport has no \(key) counted from today.")
    }
    return days
}
var calendar = Calendar(identifier: .gregorian)
calendar.timeZone = .current
func day(_ offset: Int) -> (year: Int, month: Int, day: Int) {
    let date = calendar.date(byAdding: .day, value: offset, to: calendar.startOfDay(for: Date()))!
    let parts = calendar.dateComponents([.year, .month, .day], from: date)
    return (parts.year!, parts.month!, parts.day!)
}

let passport = ScreenshotPictures.Passport(issued: day(days("document.issueDate")), expires: day(days("document.expiry")))
let pictures: [(String, Data?)] = [
    ("passport.jpg", ScreenshotPictures.jpeg(width: 1600, height: 1126) { ScreenshotPictures.drawPassport(passport, size: $0, in: $1) }),
    ("pawpaw.jpg", ScreenshotPictures.jpeg(width: 1200, height: 1200) { ScreenshotPictures.drawPawPaw(size: $0, in: $1) }),
]
let today = day(0)
let invoiceDay = String(format: "%02d.%02d.%04d", today.day, today.month, today.year)
let invoice = SampleInvoice.pdfData(day: invoiceDay, issuer: SampleInvoice.screenshotsIssuer, client: SampleInvoice.screenshotsClient)
for (name, data) in pictures + [("invoice.pdf", invoice)] {
    guard let data else { fail("Couldn't draw \(name).") }
    try data.write(to: output.appending(path: name))
    print(name)
}
