#!/bin/bash
# Adds a file to the release of the version in VERSION. Both apps are built at the same time, and whichever is ready
# first creates the release. Takes the file; needs GH_TOKEN.
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(cat VERSION)
gh release create "v$version" --target "$GITHUB_SHA" --title "Openings $version" \
  --notes "iPhone: download Openings.ipa below and install it with iLoader. Android: open Openings.apk on your phone." || true
# A number that was released before must not get files from another commit.
if [ "$(gh api "repos/$GITHUB_REPOSITORY/commits/v$version" --jq .sha)" != "$GITHUB_SHA" ]; then
  echo "::error::$version is already released. Put a new number in VERSION."
  exit 1
fi
gh release upload "v$version" "$1" --clobber
