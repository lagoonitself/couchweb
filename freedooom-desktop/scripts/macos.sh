#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

RAW_ARCH="${1:-${MAC_ARCH:-$(uname -m)}}"
case "$RAW_ARCH" in
  arm64|aarch64)
    NORM_ARCH='arm64'
    JDK_ARCH_PATTERN='aarch64|arm64'
    MPV_URL='https://github.com/mpv-player/mpv/releases/download/v0.42.0/mpv-v0.42.0-macos-15-arm.zip'
    MPV_SHA='be1b8d2445e6880860869c080b8710dee189721f1fa4689840db6a2c10d7be69'
    MPV_ZIP='mpv-mac-arm64.zip'
    ;;
  x86_64|x64|amd64)
    NORM_ARCH='x64'
    JDK_ARCH_PATTERN='x86_64|amd64'
    MPV_URL='https://github.com/mpv-player/mpv/releases/download/v0.42.0/mpv-v0.42.0-macos-15-intel.zip'
    MPV_SHA='2d2f34350ff844b6014c35f21ca142937275e19c0c673150a8564fcd2f3bfa14'
    MPV_ZIP='mpv-mac-x64.zip'
    ;;
  *)
    echo "Unsupported macOS arch: $RAW_ARCH" >&2
    exit 1
    ;;
esac

verify_sha256() {
  local expected="$1" file="$2"
  if command -v shasum >/dev/null 2>&1; then
    echo "$expected  $file" | shasum -a 256 -c -
  else
    echo "$expected  $file" | sha256sum -c -
  fi
}

mkdir -p vendor/dl vendor/mpv-mac

file="vendor/dl/$MPV_ZIP"
if [[ ! -f "$file" ]]; then
  curl -fL --retry 3 "$MPV_URL" -o "$file.part"
  mv "$file.part" "$file"
fi
verify_sha256 "$MPV_SHA" "$file"

if [[ ! -x vendor/mpv-mac/mpv.app/Contents/MacOS/mpv ]] || [[ "$(cat vendor/mpv-mac/.arch 2>/dev/null || true)" != "$NORM_ARCH" ]]; then
  rm -rf vendor/mpv-mac
  mkdir -p vendor/mpv-mac
  unzip -q -o "$file" -d vendor/mpv-mac
  tar -xzf vendor/mpv-mac/mpv.tar.gz -C vendor/mpv-mac
  rm -f vendor/mpv-mac/mpv.tar.gz vendor/mpv-mac/mpv.app/Contents/MacOS/.gitkeep
  printf '%s\n' "$NORM_ARCH" > vendor/mpv-mac/.arch
fi

# Build compact macOS JRE via jlink from local JDK 21 matching target arch
if [[ ! -x build/jre-mac/bin/java ]] \
  || [[ "$(cat build/jre-mac/.arch 2>/dev/null || true)" != "$NORM_ARCH" ]] \
  || ! grep -q 'java\.xml' build/jre-mac/release 2>/dev/null; then
  JDK_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"
  if [[ ! -x "$JDK_HOME/bin/jlink" ]]; then
    echo "JDK 21 with jlink not found at JDK_HOME=$JDK_HOME" >&2
    exit 1
  fi
  if [[ -f "$JDK_HOME/release" ]]; then
    jdk_os_arch="$(sed -n 's/^OS_ARCH="\([^"]*\)"/\1/p' "$JDK_HOME/release")"
    if [[ -n "$jdk_os_arch" ]] && ! [[ "$jdk_os_arch" =~ ^($JDK_ARCH_PATTERN)$ ]]; then
      echo "JDK at $JDK_HOME targets '$jdk_os_arch', but macOS build target is '$NORM_ARCH'. Point JAVA_HOME to a $NORM_ARCH JDK 21." >&2
      exit 1
    fi
  fi
  rm -rf build/jre-mac
  "$JDK_HOME/bin/jlink" \
    --module-path "$JDK_HOME/jmods" \
    --add-modules java.base,java.logging,java.net.http,java.xml,jdk.httpserver,jdk.crypto.ec,jdk.charsets,jdk.unsupported \
    --no-header-files --no-man-pages --strip-debug --compress=zip-6 \
    --output build/jre-mac
  printf '%s\n' "$NORM_ARCH" > build/jre-mac/.arch
fi

# Generate macOS .icns icon from build-res/icon.png if missing
if [[ ! -f build-res/icon.icns ]]; then
  tmp_icon_dir="$(mktemp -d)"
  trap 'rm -rf "$tmp_icon_dir"' EXIT
  iconset="$tmp_icon_dir/icon.iconset"
  mkdir -p "$iconset"
  for sz in 16 32 128 256 512; do
    sips -z "$sz" "$sz" build-res/icon.png --out "$iconset/icon_${sz}x${sz}.png" >/dev/null
    sz2=$((sz * 2))
    sips -z "$sz2" "$sz2" build-res/icon.png --out "$iconset/icon_${sz}x${sz}@2x.png" >/dev/null
  done
  iconutil -c icns "$iconset" -o build-res/icon.icns
fi
