#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SOURCE="$ROOT/app"
TARGET="$ROOT/android/app/src/main/assets/www"
mkdir -p "$TARGET"

for asset in index.html android-bridge.js manifest.webmanifest service-worker.js icon.svg; do
  if [[ ! -s "$SOURCE/$asset" ]]; then
    echo "Missing or empty web asset: app/$asset" >&2
    exit 1
  fi
  cp "$SOURCE/$asset" "$TARGET/$asset"
done

for asset in index.html android-bridge.js manifest.webmanifest service-worker.js icon.svg; do
  cmp "$SOURCE/$asset" "$TARGET/$asset"
done

echo "Synced the five web assets into the Android APK bundle."
