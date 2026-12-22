import AVFoundation
import ProveitCore
import Testing
@testable import proveit

struct ShareCardTests {
    @Test(arguments: ShareCard.Shape.allCases)
    func videoHasTheCardsSizeAndTheTimelapsesLength(_ shape: ShareCard.Shape) async throws {
        let film = FilmTests()
        try film.film(20, "s")
        #expect(await Film.make("s", film.files) == .ready)
        let card = ShareCard(length: 5040, tag: "a very long tag that cannot possibly fit", shape: shape)
        let picture = try #require(card.image(footage: nil))
        #expect(picture.width == Int(shape.size.width) && picture.height == Int(shape.size.height))
        let file = try await card.video(film.files.video("s"))
        #expect(await Film.check(file, frames: 20))
        let track = try #require(try await AVURLAsset(url: file).loadTracks(withMediaType: .video).first)
        #expect(try await track.load(.naturalSize) == shape.size)
    }
}
