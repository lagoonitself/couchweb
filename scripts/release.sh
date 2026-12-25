#!/usr/bin/env bash
set -euo pipefail

# One-command OTA release builder & publisher for Lagoon Movies.
# Usage: bash scripts/release.sh <version> <android_version_code> [release_notes]
# Example: bash scripts/release.sh 2.5.0 12 "Over-the-air updates, cleaner player UI, fixed Explore banner."

VERSION="${1:?Usage: bash scripts/release.sh <version> <versionCode> [notes]}"
VCODE="${2:?Usage: bash scripts/release.sh <version> <versionCode> [notes]}"
NOTES="${3:-Bug fixes and playback improvements.}"
TAG="v${VERSION}"
REPO="lagoonitself/lagoon-movies"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/build/release-${TAG}"

# Phones and TVs refuse an update signed with another key, so releases always use this one.
export LAGOON_TV_KEYSTORE="${LAGOON_TV_KEYSTORE:-$HOME/.config/lagoon-movies/release.keystore}"
export LAGOON_MOBILE_KEYSTORE="${LAGOON_MOBILE_KEYSTORE:-$LAGOON_TV_KEYSTORE}"
[[ -f "$LAGOON_TV_KEYSTORE" ]] || { echo "Release key not found: $LAGOON_TV_KEYSTORE" >&2; exit 1; }

rm -rf "$OUT"
mkdir -p "$OUT"

echo "==> Updating version metadata to ${VERSION} (versionCode ${VCODE})..."
sed -i -E "s/android:versionCode=\"[0-9]+\"/android:versionCode=\"${VCODE}\"/" \
  "$ROOT/freedooom/AndroidManifest.xml" "$ROOT/freedooom-mobile/AndroidManifest.xml"
sed -i -E "s/android:versionName=\"[^\"]+\"/android:versionName=\"${VERSION}\"/" \
  "$ROOT/freedooom/AndroidManifest.xml"
sed -i -E "s/android:versionName=\"[^\"]+\"/android:versionName=\"${VERSION}-mobile\"/" \
  "$ROOT/freedooom-mobile/AndroidManifest.xml"
node -e '
const fs = require("fs"), p = process.argv[1], v = process.argv[2];
const pkg = JSON.parse(fs.readFileSync(p, "utf8"));
pkg.version = v;
pkg.description = `Lagoon Movies Desktop · v${v} by Anil (lagoonitself)`;
fs.writeFileSync(p, JSON.stringify(pkg, null, 2) + "\n");
' "$ROOT/freedooom-desktop/package.json" "$VERSION"

echo "==> Building Android TV APK..."
bash "$ROOT/freedooom/build.sh"
cp "$ROOT/freedooom/build/freedooom.apk" "$OUT/lagoon-tv.apk"

echo "==> Building Android Mobile APK..."
bash "$ROOT/freedooom-mobile/build.sh"
cp "$ROOT/freedooom-mobile/build/freedooom-mobile.apk" "$OUT/lagoon-mobile.apk"

SIGNER="${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools/35.0.0/apksigner"
for apk in lagoon-tv lagoon-mobile; do
  "$SIGNER" verify --print-certs "$OUT/$apk.apk" | grep -q "$(cat "$ROOT/release-cert.sha256")" ||
    { echo "$apk.apk is not signed with the release key. Installed apps would refuse it." >&2; exit 1; }
done

echo "==> Building Desktop engine + Linux tarball..."
(cd "$ROOT/freedooom-desktop" && npm run linux)
cp "$ROOT/freedooom-desktop/build/lagoon-desktop-linux.tar.gz" "$OUT/lagoon-desktop-linux.tar.gz"

echo "==> Building Windows Setup & Portable installers..."
(cd "$ROOT/freedooom-desktop" && npm run windows)
cp "$ROOT/freedooom-desktop/dist/Lagoon-Setup.exe" "$OUT/Lagoon-Setup.exe"
cp "$ROOT/freedooom-desktop/dist/Lagoon-Portable.exe" "$OUT/Lagoon-Portable.exe"

MAC_ARM64_SRC="${MAC_ARM64_DMG:-$ROOT/freedooom-desktop/dist/Lagoon-Movies-arm64.dmg}"
MAC_X64_SRC="${MAC_X64_DMG:-$ROOT/freedooom-desktop/dist/Lagoon-Movies-x64.dmg}"
if [[ "$(uname -s)" == "Darwin" && ! -f "$MAC_ARM64_SRC" && ! -f "$MAC_X64_SRC" ]]; then
  echo "==> Building macOS DMG..."
  (cd "$ROOT/freedooom-desktop" && npm run mac)
fi
if [[ -f "$MAC_ARM64_SRC" ]]; then
  cp "$MAC_ARM64_SRC" "$OUT/Lagoon-Movies-arm64.dmg"
fi
if [[ -f "$MAC_X64_SRC" ]]; then
  cp "$MAC_X64_SRC" "$OUT/Lagoon-Movies-x64.dmg"
fi

echo "==> Generating SHA256SUMS.txt & update.json..."
SHA_FILES=(lagoon-tv.apk lagoon-mobile.apk Lagoon-Setup.exe Lagoon-Portable.exe lagoon-desktop-linux.tar.gz)
[[ -f "$OUT/Lagoon-Movies-arm64.dmg" ]] && SHA_FILES+=(Lagoon-Movies-arm64.dmg)
[[ -f "$OUT/Lagoon-Movies-x64.dmg" ]] && SHA_FILES+=(Lagoon-Movies-x64.dmg)
(cd "$OUT" && sha256sum "${SHA_FILES[@]}" > SHA256SUMS.txt)

node -e '
const fs = require("fs"), path = require("path"), crypto = require("crypto");
const [outDir, version, vcode, tag, repo, notes] = process.argv.slice(1);
const base = `https://github.com/${repo}/releases/download/${tag}`;
const sha = f => crypto.createHash("sha256").update(fs.readFileSync(path.join(outDir, f))).digest("hex");
const assets = {
  "android-tv": { url: `${base}/lagoon-tv.apk`, sha256: sha("lagoon-tv.apk") },
  "android-mobile": { url: `${base}/lagoon-mobile.apk`, sha256: sha("lagoon-mobile.apk") },
  "windows-setup": { url: `${base}/Lagoon-Setup.exe`, sha256: sha("Lagoon-Setup.exe") },
  "windows-portable": { url: `${base}/Lagoon-Portable.exe`, sha256: sha("Lagoon-Portable.exe") },
  "linux": { url: `${base}/lagoon-desktop-linux.tar.gz`, sha256: sha("lagoon-desktop-linux.tar.gz") }
};
if (fs.existsSync(path.join(outDir, "Lagoon-Movies-arm64.dmg"))) {
  assets["macos-arm64"] = { url: `${base}/Lagoon-Movies-arm64.dmg`, sha256: sha("Lagoon-Movies-arm64.dmg") };
}
if (fs.existsSync(path.join(outDir, "Lagoon-Movies-x64.dmg"))) {
  assets["macos-x64"] = { url: `${base}/Lagoon-Movies-x64.dmg`, sha256: sha("Lagoon-Movies-x64.dmg") };
}
const manifest = {
  version,
  versionCode: Number(vcode),
  notes,
  releaseUrl: `https://github.com/${repo}/releases/tag/${tag}`,
  assets
};
fs.writeFileSync(path.join(outDir, "update.json"), JSON.stringify(manifest, null, 2) + "\n");
' "$OUT" "$VERSION" "$VCODE" "$TAG" "$REPO" "$NOTES"

echo "==> Release artifacts ready in $OUT:"
ls -lh "$OUT"
cat "$OUT/update.json"
