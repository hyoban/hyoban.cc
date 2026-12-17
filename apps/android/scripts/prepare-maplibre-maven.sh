#!/usr/bin/env bash

set -euo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repository_root="${MAPLIBRE_MAVEN_ROOT:-$script_dir/../.maplibre-maven}"
download_dir="$(mktemp -d)"

cleanup() {
  rm -rf "$download_dir"
}
trap cleanup EXIT

download_repository() {
  local name="$1"
  local url="$2"
  local expected_sha256="$3"
  local destination="$4"
  local archive="$download_dir/$name.zip"

  curl --fail --location --retry 3 --silent --show-error --output "$archive" "$url"
  printf '%s  %s\n' "$expected_sha256" "$archive" | shasum -a 256 --check --status
  mkdir -p "$destination"
  unzip -oq "$archive" -d "$destination"
}

download_repository \
  "maplibre-native-ffi" \
  "https://github.com/hyoban/maplibre-native-ffi/releases/download/here-android-v0.202611.0-hyoban.6/maplibre-native-ffi-maven-0.202611.0-hyoban.6.zip" \
  "a418d57af5400ebc13babef2a35e5f3aee9f20036bd0e13d1a0b9230c7e430d7" \
  "$repository_root/native-ffi"

download_repository \
  "maplibre-compose" \
  "https://github.com/hyoban/maplibre-compose/releases/download/here-android-v0.21.0-hyoban.7/maplibre-compose-maven-0.21.0-hyoban.7.zip" \
  "2239fc1fada3bca5b226e7eb2d8bc560bd837a4a6ffe60317eea6e200f3626f2" \
  "$repository_root/compose"

printf 'MapLibre Maven repositories are ready in %s\n' "$repository_root"
