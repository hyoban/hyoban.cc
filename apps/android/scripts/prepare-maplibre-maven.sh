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
  "https://github.com/hyoban/maplibre-native-ffi/releases/download/here-android-v0.202611.0-hyoban.4/maplibre-native-ffi-maven-0.202611.0-hyoban.4.zip" \
  "cf96f767a0df6dc83cc5a485cc91fba46f6b05be823dfdc95f9bb427d9eb828a" \
  "$repository_root/native-ffi"

download_repository \
  "maplibre-compose" \
  "https://github.com/hyoban/maplibre-compose/releases/download/here-android-v0.21.0-hyoban.5/maplibre-compose-maven-0.21.0-hyoban.5.zip" \
  "981645fb2e5ab4493937178d67d6ca7af80b389319894aaedcebf5af8bfca829" \
  "$repository_root/compose"

printf 'MapLibre Maven repositories are ready in %s\n' "$repository_root"
