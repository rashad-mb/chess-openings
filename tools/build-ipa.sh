#!/bin/bash
# Builds Openings.ipa on a Mac. Takes the build number; the version is in VERSION. Nothing is signed: iLoader does that on install.
set -euo pipefail
cd "$(dirname "$0")/.."
tools/xcodegen.sh
xcodebuild build -project Openings.xcodeproj -scheme Openings -configuration Release \
  -destination 'generic/platform=iOS' -derivedDataPath build \
  MARKETING_VERSION="$(cat VERSION)" CURRENT_PROJECT_VERSION="$1" \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO | grep -E 'error: |App/.*warning: |\*\* BUILD'
rm -rf Payload Openings.ipa
mkdir Payload
cp -R build/Build/Products/Release-iphoneos/Openings.app Payload/
zip -qry Openings.ipa Payload
ls -l Openings.ipa
