#!/bin/sh
# Writes ios/Site.xcconfig, what the iPhone app's build takes from the repository's
# site.config.json; with --check, only says whether it is current.
set -eu

cd "$(dirname "$0")/.."
file=ios/Site.xcconfig
wanted="// Generated from site.config.json by apps/apple/scripts/ios-config.sh. Do not edit by hand.
HERE_APPLICATION_ID = $(plutil -extract android.applicationId raw -o - ../../site.config.json)"

if [ "${1:-}" = "--check" ]; then
  [ "$(cat "$file")" = "$wanted" ] || { echo "$file is out of date: run apps/apple/scripts/ios-config.sh" >&2; exit 1; }
else
  printf '%s\n' "$wanted" > "$file"
fi
