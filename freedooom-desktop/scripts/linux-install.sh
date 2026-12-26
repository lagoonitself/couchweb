#!/usr/bin/env bash
# Installs Lagoon Movies for this user. The app runs it again for every in-app update.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
INST="$HOME/.local/share/freedooom"
BIN="$HOME/.local/bin"
APPS="$HOME/.local/share/applications"
mkdir -p "$BIN" "$APPS" "$(dirname "$INST")"

# Put the whole new version in place at once, so files dropped from it don't stay behind.
rm -rf "$INST.new" "$INST.old"
mkdir "$INST.new"
cp -r "$HERE/." "$INST.new/"
if [ -e "$INST" ]; then mv "$INST" "$INST.old"; fi
mv "$INST.new" "$INST"
rm -rf "$INST.old"

rm -f "$BIN/freedooom"
cat > "$BIN/freedooom" <<'EOF'
#!/usr/bin/env bash
set -eu
unset ELECTRON_RUN_AS_NODE ELECTRON_FORCE_IS_PACKAGED FREEDOOOM_MPV
APP="$HOME/.local/share/freedooom"

# After an in-app update the old copy starts this one. Wait until it has closed.
if tr '\0' ' ' 2>/dev/null < "/proc/$PPID/cmdline" | grep -q "electron.*$APP"; then
  for _ in $(seq 1 60); do
    kill -0 "$PPID" 2>/dev/null || break
    sleep 0.25
  done
fi

# Electron and Java are looked up at every start: a system update can move them.
ELECTRON="$(command -v electron || ls /usr/lib/electron*/electron 2>/dev/null | sort -V | tail -n 1 || true)"
if [ -z "$ELECTRON" ]; then
  echo "Lagoon Movies needs electron, java 21+ and mpv. Electron was not found." >&2
  command -v notify-send >/dev/null && notify-send "Lagoon Movies" "Install electron to open the app." || true
  exit 1
fi
if [ -z "${JAVA_HOME:-}" ]; then
  for home in "$HOME"/.local/share/mise/installs/java/temurin-21 /usr/lib/jvm/java-21-openjdk /usr/lib/jvm/default; do
    if [ -x "$home/bin/java" ]; then export JAVA_HOME="$home"; break; fi
  done
fi
exec "$ELECTRON" --disable-features=Vulkan --class=freedooom --name=freedooom "$APP"
EOF
chmod +x "$BIN/freedooom"
ln -sf "$BIN/freedooom" "$BIN/lagoon"

cat > "$APPS/freedooom.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Lagoon Movies
Comment=Browse and play movies and shows
Exec=$BIN/freedooom
Icon=$INST/build-res/icon.png
StartupWMClass=freedooom
Terminal=false
Categories=AudioVideo;Video;Player;
Keywords=Movies;Shows;Streaming;Lagoon;
EOF
# 2.4.0 had its own menu entry. It would open this version under the old name and logo.
if grep -qsxF "Exec=$BIN/lagoon" "$APPS/lagoon.desktop"; then rm -f "$APPS/lagoon.desktop"; fi
command -v update-desktop-database >/dev/null && update-desktop-database "$APPS" || true
echo "Installed Lagoon Movies to $INST (launchers: $BIN/lagoon, $BIN/freedooom)"
