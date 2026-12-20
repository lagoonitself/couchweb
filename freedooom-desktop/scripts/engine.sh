#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
src=engine/src/com/freedooom/tv
if command -v sha256sum >/dev/null 2>&1; then
  (cd "$src" && sha256sum --check --quiet ../../../../V9-ENGINE.sha256)
else
  (cd "$src" && shasum -a 256 --check --quiet ../../../../V9-ENGINE.sha256)
fi
mkdir -p build/classes
javac --release 21 -encoding UTF-8 -d build/classes "$src"/*.java
jar --create --file build/freedooom-engine.jar --main-class com.freedooom.tv.DesktopMain -C build/classes .
