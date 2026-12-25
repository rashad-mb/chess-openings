#!/bin/bash
# Runs one of the walkthrough tests in the simulator and packs its screenshots, also when the test fails.
# Takes the test's name, and the chess.com username from TEST_RUNNER_CHESS_USERNAME, which xcodebuild hands to the test.
set -euo pipefail
cd "$(dirname "$0")/.."
tools/xcodegen.sh
id=$(xcrun simctl list devices available -j | python3 -c "import json,sys; d=json.load(sys.stdin)['devices']; print([x['udid'] for k in sorted(d) if 'iOS-26' in k for x in d[k] if x['name'].startswith('iPhone 17')][0])")
status=0
xcodebuild test -project Openings.xcodeproj -scheme Openings -destination "id=$id" -only-testing:"UITests/WalkthroughTests/$1" \
  -derivedDataPath build -resultBundlePath result.xcresult CODE_SIGNING_ALLOWED=NO | grep -E 'error: |App/.*warning: |Test Case|\*\* TEST' || status=$?
xcrun xcresulttool export attachments --path result.xcresult --output-path screenshots
zip -qrj screenshots.zip screenshots
exit $status
