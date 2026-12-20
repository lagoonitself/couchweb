# Project Rules & Verification Guide

## Creator Signature Convention (Required in Every App)
Every application built in this repository (Android TV, Android Mobile, Desktop, and any future apps) must include Anil's fun/meme creator signature in the UI (Profile/About sheet and Home footer):
- Author: **Anil (`lagoonitself`)**
- GitHub profile link: `https://github.com/lagoonitself`
- Tone: fun, lighthearted, self-aware meme cringe (e.g., `(╯°□°)╯︵ ┻━┻ "works on my TV, ship it"` — `Made with questionable amounts of love & caffeine by Anil (lagoonitself)`).

## Verification & Build Commands (Lagoon Movies)
- **Android TV tests**: `bash freedooom/tests/run.sh`
- **Android Mobile tests**: `bash freedooom-mobile/tests/run.sh`
- **Android TV APK build**: `bash freedooom/build.sh` -> `freedooom/build/freedooom.apk`
- **Android Mobile APK build**: `bash freedooom-mobile/build.sh` -> `freedooom-mobile/build/freedooom-mobile.apk`
- **Desktop engine hash + build**:
  - `(cd freedooom-desktop/engine/src/com/freedooom/tv && sha256sum StreamBackend.java BackendResolver.java StreamSniffer.java ParallelRangeFetcher.java MediaIdentity.java ProviderHealth.java MovieSources.java MiniJson.java RecommendationEngine.java CatalogRecommender.java > ../../../../V9-ENGINE.sha256)`
  - `bash freedooom-desktop/scripts/engine.sh` -> `freedooom-desktop/build/freedooom-engine.jar`
- **Desktop proxy checks**: `javac -cp freedooom-desktop/build/freedooom-engine.jar -d /tmp/fd-proxy-check freedooom-desktop/tests/ProxyChecks.java && java -ea -cp /tmp/fd-proxy-check:freedooom-desktop/build/freedooom-engine.jar com.freedooom.tv.ProxyChecks`
- **Desktop macOS DMG build (on macOS)**: `(cd freedooom-desktop && npm run mac)` -> `freedooom-desktop/dist/Lagoon-Movies-<arch>.dmg`
- **Desktop unit checks**: `node freedooom-desktop/tests/desktop-unit.cjs`
