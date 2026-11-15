// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "NicoCore",
    platforms: [.iOS(.v17), .watchOS(.v10), .macOS(.v13)],
    products: [
        .library(name: "NicoCore", targets: ["NicoCore"])
    ],
    targets: [
        .target(name: "NicoCore"),
        .testTarget(name: "NicoCoreTests", dependencies: ["NicoCore"])
    ]
)
