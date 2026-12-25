#!/bin/bash
# Makes the Xcode project. Downloads XcodeGen, because Homebrew can take minutes.
set -euo pipefail
cd "$(dirname "$0")/.."
dir=$(mktemp -d)
curl -fsSL --retry 3 -o "$dir/xcodegen.zip" https://github.com/yonaskolb/XcodeGen/releases/latest/download/xcodegen.zip
unzip -q "$dir/xcodegen.zip" -d "$dir"
"$dir/xcodegen/bin/xcodegen" generate
