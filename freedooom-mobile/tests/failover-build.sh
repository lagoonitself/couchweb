#!/usr/bin/env bash
# Build a throwaway copy with a failing Catflix link. Install the normal
# APK again after testing. No test routes are present in the normal package.
set -eu
cd "$(dirname "$0")/.."
test -f build/debug.keystore
target=build/failover
mkdir -p "$target/build"
cp -r src res assets AndroidManifest.xml dependencies.sh build.sh "$target"
cp -r build/debug.keystore build/deps "$target/build"
cd "$target"
python3 - <<'PY'
from pathlib import Path
p=Path('src/MainActivity.java')
s=p.read_text().replace('p.loadUrl(url);','''if (!directory && host.equals("catflix.mov"))
            p.post(()->leaveSite(p,true));
        else p.loadUrl(url);''')
assert 'if (!directory && host.equals("catflix.mov"))' in s
p.write_text(s)
PY
./build.sh
