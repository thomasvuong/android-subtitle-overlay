// swift-tools-version: 5.9
import PackageDescription

// Frameworks/SherpaOnnxC.xcframework is made by ios/scripts/fetch-deps.sh
let package = Package(
    name: "CaptionEngine",
    platforms: [.iOS(.v16), .macOS(.v14)],
    products: [.library(name: "CaptionEngine", targets: ["CaptionEngine"])],
    dependencies: [.package(path: "../CaptionCore")],
    targets: [
        .binaryTarget(name: "SherpaOnnxC", path: "Frameworks/SherpaOnnxC.xcframework"),
        .target(name: "CaptionEngine", dependencies: ["CaptionCore", "SherpaOnnxC"],
                linkerSettings: [.linkedLibrary("c++")]),
        .executableTarget(name: "caption-harness", dependencies: ["CaptionEngine", "CaptionCore"]),
    ]
)
