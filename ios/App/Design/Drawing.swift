import SwiftUI

/// Handwriting read from one of the SVG files in design/.
///
/// It understands what those files use and nothing more: <path> with absolute
/// M, C and L commands, and one <circle>, which is the red dot.
struct Drawing {
    var viewBox: CGRect
    var strokeWidth: CGFloat
    var strokes: [Path]
    var dot: CGRect?

    // Lazily loaded once, on first use, and safe to read from any thread.
    static let full = Drawing(named: "wordmark-full")
    static let short = Drawing(named: "wordmark")
    static let questions = Drawing(named: "question-marks")

    /// Stops the program if the file is missing or unreadable. The files ship
    /// inside the app, so that is a build mistake and the tests catch it.
    init(named name: String) {
        guard let url = Bundle.main.url(forResource: name, withExtension: "svg"),
              let data = try? Data(contentsOf: url),
              let drawing = Drawing(svg: data)
        else { fatalError("bad drawing: \(name).svg") }
        self = drawing
    }

    // init? is an initialiser that may return nil.
    init?(svg: Data) {
        let reader = SVGReader()
        let parser = XMLParser(data: svg)
        parser.delegate = reader
        guard parser.parse(), !reader.failed,
              let viewBox = reader.viewBox, !reader.strokes.isEmpty
        else { return nil }
        self.viewBox = viewBox
        strokeWidth = reader.strokeWidth
        strokes = reader.strokes
        dot = reader.dot
    }
}

/// XMLParser calls back into an object for each element, much like a SAX
/// parser. It is a class because the parser keeps a reference to it.
private final class SVGReader: NSObject, XMLParserDelegate {
    var viewBox: CGRect?
    var strokeWidth: CGFloat = 1
    var strokes: [Path] = []
    var dot: CGRect?
    var failed = false

    func parser(
        _ parser: XMLParser, didStartElement element: String,
        namespaceURI: String?, qualifiedName: String?,
        attributes: [String: String] = [:]
    ) {
        switch element {
        case "svg":
            let n = (attributes["viewBox"] ?? "").split(separator: " ").compactMap { Double($0) }
            if n.count == 4 { viewBox = CGRect(x: n[0], y: n[1], width: n[2], height: n[3]) }
            strokeWidth = Double(attributes["stroke-width"] ?? "").map { CGFloat($0) } ?? 1
        case "path":
            if let path = Path(svg: attributes["d"] ?? "") {
                strokes.append(path)
            } else {
                failed = true
            }
        case "circle":
            let n = ["cx", "cy", "r"].compactMap { Double(attributes[$0] ?? "") }
            guard n.count == 3 else { failed = true; return }
            dot = CGRect(x: n[0] - n[2], y: n[1] - n[2], width: 2 * n[2], height: 2 * n[2])
        default:
            break
        }
    }
}

extension Path {
    /// Reads an SVG path made of absolute M, C and L commands.
    init?(svg d: String) {
        self.init()
        var rest = Substring(d)
        while let command = rest.popFirst() {
            let end = rest.firstIndex(where: \.isLetter) ?? rest.endIndex
            let numbers = rest[..<end]
                .split(whereSeparator: { $0 == "," || $0.isWhitespace })
                .map { Double($0) }
            rest = rest[end...]

            var p: [CGPoint] = []
            guard numbers.count.isMultiple(of: 2) else { return nil }
            for i in stride(from: 0, to: numbers.count, by: 2) {
                guard let x = numbers[i], let y = numbers[i + 1] else { return nil }
                p.append(CGPoint(x: x, y: y))
            }

            switch command {
            case "M" where p.count == 1:
                move(to: p[0])
            case "L" where !p.isEmpty:
                p.forEach { addLine(to: $0) }
            case "C" where !p.isEmpty && p.count.isMultiple(of: 3):
                for i in stride(from: 0, to: p.count, by: 3) {
                    addCurve(to: p[i + 2], control1: p[i], control2: p[i + 1])
                }
            default:
                return nil
            }
        }
        if isEmpty { return nil }
    }

    /// Approximate length, good enough to time a pen by.
    var length: CGFloat {
        var total: CGFloat = 0
        var last = CGPoint.zero
        forEach { element in
            switch element {
            case .move(let to):
                last = to
            case .line(let to):
                total += hypot(to.x - last.x, to.y - last.y)
                last = to
            case .curve(let to, let c1, let c2):
                let from = last
                for step in 1...16 {
                    let t = CGFloat(step) / 16, u = 1 - t
                    let a = u * u * u, b = 3 * u * u * t, c = 3 * u * t * t, d = t * t * t
                    let next = CGPoint(
                        x: a * from.x + b * c1.x + c * c2.x + d * to.x,
                        y: a * from.y + b * c1.y + c * c2.y + d * to.y
                    )
                    total += hypot(next.x - last.x, next.y - last.y)
                    last = next
                }
            case .quadCurve, .closeSubpath:
                break // init(svg:) never makes these
            }
        }
        return total
    }
}
