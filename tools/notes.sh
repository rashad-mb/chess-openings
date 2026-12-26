#!/bin/bash
# Prints the release notes of the version in VERSION: its section of CHANGELOG.md, and how to install. Fails when
# there is none, so that no version goes out without notes.
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(cat VERSION)
notes=$(awk -v title="## $version" '$0 == title { on = 1; next } /^## / { on = 0 } on' CHANGELOG.md)
if [ -z "${notes//[[:space:]]/}" ]; then
  echo "::error::Describe version $version in CHANGELOG.md, under \"## $version\"." >&2
  exit 1
fi
echo "$notes"
echo
echo "**Install:** on iPhone, download Openings.ipa below and install it with iLoader. On Android, open Openings.apk on your phone."
