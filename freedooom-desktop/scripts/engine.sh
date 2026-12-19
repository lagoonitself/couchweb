#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
src=engine/src/com/freedooom/tv
(cd "$src" && sha256sum --check --quiet ../../../../V9-ENGINE.sha256)
mkdir -p build/classes
javac --release 21 -encoding UTF-8 -d build/classes "$src"/*.java
jar --create --file build/freedooom-engine.jar --main-class com.freedooom.tv.DesktopMain -C build/classes .
