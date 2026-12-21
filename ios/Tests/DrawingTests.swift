import SwiftUI
import Testing
@testable import proveit // also lets the tests see non-public names

struct DrawingTests {
    @Test func bundledWordmarksLoad() {
        #expect(Drawing.full.strokes.count == 19)
        #expect(Drawing.full.dot == CGRect(x: 1364, y: 252, width: 40, height: 40))
        #expect(Drawing.full.viewBox == CGRect(x: 40, y: 36, width: 1400, height: 384))
        #expect(Drawing.short.strokes.count == 11)
        #expect(Drawing.short.dot == nil)
    }

    @Test func readsCurvesAndLines() throws {
        let path = try #require(Path(svg: "M0,0L30,40C30,40 30,50 30,60"))
        #expect(abs(path.length - 70) < 0.01)
    }

    @Test(arguments: ["", "M1", "M1,x", "Q1,2 3,4", "C1,2 3,4"])
    func rejectsWhatItCannotDraw(_ d: String) {
        #expect(Path(svg: d) == nil)
    }

    /// The reference in phone-start.html drops the red dot at 2.44 seconds.
    @Test func penKeepsTheReferencePace() {
        let timing = PenTiming(.full)
        #expect(abs(timing.dot - 2.44) < 0.15)
    }
}
