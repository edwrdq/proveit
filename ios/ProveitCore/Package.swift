// swift-tools-version: 6.0
// A Swift package is roughly a Go module. This one has no UI code and also
// builds on Linux, so its tests run without a Mac: scripts/test-core
import PackageDescription

let package = Package(
    name: "ProveitCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "ProveitCore", targets: ["ProveitCore"])],
    targets: [
        // Lets Swift import the C header of the SQLite that comes with the system.
        .systemLibrary(name: "CSQLite", providers: [.apt(["libsqlite3-dev"])]),
        .target(name: "ProveitCore", dependencies: ["CSQLite"]),
        .testTarget(name: "ProveitCoreTests", dependencies: ["ProveitCore"]),
    ]
)
