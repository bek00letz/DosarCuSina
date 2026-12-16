import CoreGraphics
import CoreText
import Foundation

/// The practice invoice: placeholder data only, never a real firm, plate or person.
///
/// Drawn with Core Graphics and Core Text alone, so the same drawing also runs on a Mac outside the
/// app: Google Play's screenshots read it on Android, drawn by `scripts/screenshot-pictures.sh`
/// (marketing/screenshot-pictures/) with this file compiled in. The app writes it with `writePDF`.
enum SampleInvoice {
    static let issuer = "Service Exemplu SRL"
    static let client = "Ion Exemplu"
    static let car = "VW Golf 2018"
    static let plate = "B 123 ABC"
    static let lines: [(name: String, amount: Decimal)] = [
        ("Schimb ulei și filtru de ulei", 420),
        ("Plăcuțe frână față", 380),
        ("Manoperă", 200),
    ]
    static var total: Decimal { lines.reduce(0) { $0 + $1.amount } }

    /// The store screenshots' invoice, in their household's names (`ScreenshotHousehold`): the garage
    /// that services the car, and Ana. Kept here so the app's screenshots and Google Play's read
    /// the same invoice.
    static let screenshotsIssuer = "Service Auto Nord SRL"
    static let screenshotsClient = "Ana Dosarescu"

    /// An A4 page in points.
    private static let page = CGRect(x: 0, y: 0, width: 595, height: 842)
    private static let margin: CGFloat = 56

    /// Font weights, as the system font names them (UIFont.Weight's values).
    private enum Weight: CGFloat {
        case regular = 0
        case semibold = 0.3
        case bold = 0.4
    }

    /// The invoice's PDF: `day` is its date as the invoice prints it (`DosarFormat.numericDay`).
    static func pdfData(day: String, issuer: String = SampleInvoice.issuer, client: String = SampleInvoice.client) -> Data {
        let data = NSMutableData()
        var box = page
        guard let consumer = CGDataConsumer(data: data as CFMutableData),
              let context = CGContext(consumer: consumer, mediaBox: &box, nil) else { return Data() }
        context.beginPDFPage(nil)
        // `y` counts down from the page's top, as the lines are read; each line hangs from it.
        var y: CGFloat = 60
        func draw(_ text: String, size: CGFloat, weight: Weight = .regular, right: Bool = false) {
            let line = Self.line(text, size: size, weight: weight)
            var ascent: CGFloat = 0
            let width = CGFloat(CTLineGetTypographicBounds(line, &ascent, nil, nil))
            context.textPosition = CGPoint(x: right ? page.width - margin - width : margin, y: page.height - y - ascent)
            CTLineDraw(line, context)
        }
        draw(issuer, size: 20, weight: .bold)
        y += 28
        draw("Str. Exemplului nr. 1, București", size: 11)
        y += 40
        draw("FACTURĂ nr. EX-0001", size: 16, weight: .semibold)
        y += 22
        draw("Data facturii: \(day)", size: 12)
        y += 18
        draw("Client: \(client)", size: 12)
        y += 18
        draw("Autoturism: \(car), nr. înmatriculare \(plate)", size: 12)
        y += 36
        for line in lines {
            draw(line.name, size: 12)
            draw("\(NSDecimalNumber(decimal: line.amount).stringValue),00 lei", size: 12, right: true)
            y += 20
        }
        y += 16
        draw("Total de plată: \(NSDecimalNumber(decimal: total).stringValue),00 lei", size: 14, weight: .bold)
        y += 60
        draw("Factură de probă pentru Dosar cu Șină. Nu e o factură reală.", size: 10)
        context.endPDFPage()
        context.closePDF()
        return data as Data
    }

    /// One line of the system font at `size` and `weight`, in black.
    private static func line(_ text: String, size: CGFloat, weight: Weight) -> CTLine {
        let system = CTFontCreateUIFontForLanguage(.system, size, nil) ?? CTFontCreateWithName("Helvetica" as CFString, size, nil)
        let traits = [kCTFontTraitsAttribute: [kCTFontWeightTrait: weight.rawValue]] as CFDictionary
        let font = CTFontCreateWithFontDescriptor(CTFontDescriptorCreateCopyWithAttributes(CTFontCopyFontDescriptor(system), traits), size, nil)
        let attributes: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
            NSAttributedString.Key(kCTForegroundColorAttributeName as String): CGColor(gray: 0, alpha: 1),
        ]
        return CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: attributes))
    }
}
