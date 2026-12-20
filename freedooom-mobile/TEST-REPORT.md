# Freedooom Mobile Test Report

Signed local APK: `/home/anil/Projects/couchweb/freedooom-mobile/build/freedooom-mobile.apk`
SHA-256: `94ed46084f205b0cca61f02034f6f4d9ffc65b38a89f7b9205a0de4e8e3f6389`

No physical Android phone or TV was installed to or driven during this run. All evidence below comes from the local JDK/Playwright suites, desktop `ffmpeg`/`av` stream checks, and local `apksigner verify`.

## Automated Suite (`bash tests/run.sh`)

- `com.freedooom.tv.Checks`: passed (playback, identity, wrong-film guard incl. accents/Roman numerals/remake years/sequel numbers, audio-evidence, DTS Express MIME, circuit-breaker incl. `TIMEOUT`, backend parsers, 4K verification, `ParallelRangeFetcher` truncated-chunk retry, staged resolver, `MiniJson` truncation/overflow).
- `com.freedooom.tv.RankingChecks`: passed (verified 20× under randomized candidate orders).
- `tests/providers.py`: passed (226 listings; 135 FMHY grades).
- `tests/navigation.py`: passed at phone portrait (`412×915`), phone landscape (`844×390`), and tablet (`768×1024`) viewports with zero page errors and zero horizontal overflow, including corrupt `localStorage` recovery, 17-language audio sheet, Discover/Search/My list/Profile/Providers flows, series episode playback preserving `localStorage.movieSite`, and ML recommendation rails.
- `tests/site.py`: passed (21 offline embedded routes + site settings, controls bar, playback, sliders, carousel, cross-frame tests).

## Mobile-Specific Fixes Verified

- Guarded `WindowInsets.getDisplayCutout()` with `Build.VERSION.SDK_INT >= 28` in `src/PlayerControls.java` (minSdk is 26).
- Enabled `.setHandleAudioBecomingNoisy(true)` on `ExoPlayer.Builder` in `src/NativePlayer.java`.
- Removed unconditional `video.setKeepScreenOn(true)` so paused playback allows the screen to sleep.
- Synced all shared streaming/provider/wrong-film/parser fixes and updated `assets/backends.json` with TV (`freedooom`).
- Paused HTML5 `<video>`/`<audio>` in provider WebViews during `MainActivity.onPause()`.

## Build Verification

- `bash build.sh`: compiled (`javac --release 11`), dexed (`d8 --min-api 26`), aligned (`zipalign`), signed and verified (`apksigner verify`).
