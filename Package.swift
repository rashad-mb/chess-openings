// swift-tools-version: 5.9
// Only for running the logic tests on any machine: `swift test`. The app itself is described in project.yml.
import PackageDescription

let package = Package(
    name: "OpeningCore",
    targets: [
        .target(name: "OpeningCore", path: "Core"),
        .testTarget(name: "CoreTests", dependencies: ["OpeningCore"], path: "Tests", resources: [.copy("Fixtures")]),
    ]
)
