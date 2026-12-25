#!/bin/bash
# Builds Openings.ipa on a Mac. Takes the build number. Nothing is signed: iLoader does that on install.
set -euo pipefail
cd "$(dirname "$0")/.."
tools/xcodegen.sh
xcodebuild build -project Openings.xcodeproj -scheme Openings -configuration Release \
  -destination 'generic/platform=iOS' -derivedDataPath build \
  MARKETING_VERSION="1.0.$1" CURRENT_PROJECT_VERSION="$1" \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO | grep -E 'error: |App/.*warning: |\*\* BUILD'
rm -rf Payload Openings.ipa
mkdir Payload
cp -R build/Build/Products/Release-iphoneos/Openings.app Payload/
zip -qry Openings.ipa Payload
ls -l Openings.ipa
