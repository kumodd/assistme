// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "SunboProtocol",
    platforms: [
        .iOS(.v17),
        .macOS(.v14)
    ],
    products: [
        .library(
            name: "SunboProtocol",
            targets: ["SunboProtocol"]
        )
    ],
    targets: [
        .target(
            name: "SunboProtocol",
            linkerSettings: [
                .linkedLibrary("z"),
                .linkedLibrary("sqlite3")
            ]
        ),
        .testTarget(
            name: "SunboProtocolTests",
            dependencies: ["SunboProtocol"]
        )
    ]
)
