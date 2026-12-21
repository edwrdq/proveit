import CoreText
import SwiftUI

/// The references are drawn on a 390 x 844 screen. `unit` is how much bigger or
/// smaller this one is, so everything keeps its proportions and still fits.
struct Frame390 {
    let size: CGSize // the whole screen, edge to edge
    let safe: EdgeInsets
    var unit: CGFloat { min(size.width / 390, size.height / 844) }
    /// Where the references' 44 points from the top end up below the notch.
    var top: CGFloat { max(44 * unit, safe.top) }

    init(_ proxy: GeometryProxy) {
        safe = proxy.safeAreaInsets
        size = CGSize(width: proxy.size.width + safe.leading + safe.trailing,
                      height: proxy.size.height + safe.top + safe.bottom)
    }
}

enum Face {
    static let big = "SofiaSansExtraCondensed-ExtraBold"
    static let bold = "SofiaSans-Bold"
}

extension Font {
    /// Big words. They already fill the screen, so they ignore the text size setting.
    static func big(_ size: CGFloat) -> Font { .custom(Face.big, fixedSize: size) }
    /// Everything else grows with the text size setting.
    static func words(_ size: CGFloat) -> Font { .custom(Face.bold, size: size, relativeTo: .body) }
}

/// Text as an outline, for the clock: it can be filled or drawn as a thin line,
/// and it sits exactly where the reference has it. `origin` is the start of the
/// baseline.
struct Glyphs {
    let path: Path
    let width: CGFloat

    init(_ text: String, size: CGFloat, tracking: CGFloat) {
        let font = CTFontCreateWithName(Face.big as CFString, size, nil)
        var glyphs = [CGGlyph](repeating: 0, count: text.utf16.count)
        // &glyphs passes a pointer, as in C.
        CTFontGetGlyphsForCharacters(font, Array(text.utf16), &glyphs, glyphs.count)
        var path = Path(), x: CGFloat = 0
        for glyph in glyphs {
            var advance = CGSize.zero, id = glyph
            CTFontGetAdvancesForGlyphs(font, .horizontal, &id, &advance, 1)
            if let outline = CTFontCreatePathForGlyph(font, glyph, nil) {
                // Fonts have y pointing up, screens have it pointing down.
                path.addPath(Path(outline), transform: CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: x, ty: 0))
            }
            x += advance.width + tracking * size
        }
        self.path = path
        width = x
    }
}
