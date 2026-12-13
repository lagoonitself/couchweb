#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
mkdir -p build/checks
javac --release 11 -d build/checks src/MovieSources.java src/StreamSniffer.java tests/{PlaybackWatch,Checks,Providers}.java
java -ea -cp build/checks com.freedooom.tv.Checks
"${PYTHON:-python3}" tests/providers.py
"${PYTHON:-python3}" tests/navigation.py
"${PYTHON:-python3}" tests/site.py
