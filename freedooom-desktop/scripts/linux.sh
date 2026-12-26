#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/build/lagoon-desktop-linux.tar.gz"
STAGE="$(mktemp -d /tmp/lagoon-linux-XXXXXX)"
trap 'rm -rf "$STAGE"' EXIT

PKG="$STAGE/lagoon-desktop-linux"
mkdir -p "$PKG/build" "$PKG/build-res"
cp -r "$ROOT/electron" "$PKG/"
cp -r "$ROOT/ui" "$PKG/"
cp -r "$ROOT/mpv" "$PKG/"
cp "$ROOT/package.json" "$PKG/"
cp "$ROOT/build/freedooom-engine.jar" "$PKG/build/"
cp "$ROOT/build-res/icon.png" "$PKG/build-res/"
if [ -d "$ROOT/build-res/licenses" ]; then
  cp -r "$ROOT/build-res/licenses" "$PKG/build-res/"
fi

cp "$ROOT/scripts/linux-install.sh" "$PKG/install.sh"
chmod +x "$PKG/install.sh"

tar -C "$STAGE" -czf "$OUT" lagoon-desktop-linux
cp "$OUT" "$ROOT/build/freedooom-desktop-linux.tar.gz"
ls -lh "$OUT"
