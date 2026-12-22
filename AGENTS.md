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

## Activity Log
- Every app reports plays, failures and crashes to the Neon function in `activity-server/`. Android: `ActivityLog.java` + `Log.java` (use this `Log`, never `android.util.Log`; keep the TV and mobile copies identical). Desktop: `electron/activity.js`, fed by `DesktopMain.activity(...)`.
- Read it with `scripts/logs.sh` (`plays`, `problems`, `servers`, `devices`, `play ID`, `tail CODE`, `name CODE "Who"`). Start there when someone reports a problem.
- A new failure path must call `ActivityLog.problem(...)` / `DesktopMain.activity("error", ...)`. Never log full stream URLs.
- Set `LAGOON_NO_ACTIVITY=1` for desktop test runs.
