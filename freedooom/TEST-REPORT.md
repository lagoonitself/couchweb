# Provider repairs · 20 December 2026

Ten of the 11 providers return streams. I tested them on 41 Telugu titles (25 earlier misses, 15 passes and O.M) and five non-Telugu films. HungrySturdy's host has been taken down. LE MOVIE answers but plays with gaps.

| Provider | Telugu titles with sources (41) | Telugu confirmed | Seekable direct HD / 4K | What changed |
|---|---|---|---|---|
| Plavio | 38 | 26 | 22 / 5 | Nothing |
| NuviBox | 38 (was 35) | 12 (was 0) | 10 / 1 | All dubs are requested (`langs=all`), and the `movie-box.co` Referer is sent. Track headers beyond the first 64 KB of the moov are now read. |
| Archive Direct | 28 | 18 | 13 / 3 | Nothing |
| HdHub | 24 | 13 | 12 / 2 | Nothing |
| Archive Index | 23 (was 21) | 17 | 11 / 2 | The listing wait went up to 16 s, so it no longer times out (was 7 timeouts). |
| Auto | 23 (was 1) | 8 (was 1) | 7 / 1 | The listing wait went up to 18 s. Uncached scrapes take 15–17 s; cached ones take about 1 s. |
| Kydra | 19 | 1 | 1 / 0 | Nothing. It is a Portuguese add-on, so it rarely has Telugu. |
| VegaPlay | 9 (was 0) | 9 | HLS, 1080p | Decrypts the v2 sealed patches (proof of work, then a SHA-256 keystream). With ffmpeg, 1080p video and the Telugu track decode after a seek to the 1-hour mark. |
| Yastream | 0 Telugu (Korean/Japanese catalogue) | – | HLS, 720p | kisskh films labelled `S01E01` with a matching running time are kept. A rate-limit placeholder is now reported as a provider error. Over IPv6 it returns 2 streams for Parasite and for Train to Busan, and both decode. |
| LE MOVIE | 0 | – | – | Segments hidden in PNG files (XOR 0xA5) are unpacked. About 40% of segments are bare PNGs on every title tested, and LE MOVIE's own player has the same gaps. Gapped titles are rejected as unverified. |
| HungrySturdy | – | – | – | Disabled. Vercel returns `402 DEPLOYMENT_DISABLED`, and no mirror was found. |

Yastream rate-limited this network's IPv4 address for about 10 hours after the repeated audits. IPv6 requests still worked.

NuviBox only confirms Telugu on dubbed files, which are tagged `tel`. Original Telugu releases such as RRR carry one audio track tagged `und`, so they stay unconfirmed under the strict audio rule.

# Strict HD playback · 20 December 2026

The [strict playback report](STRICT-PLAYBACK.md) covers the 150-film run, the repeat with a TV codec profile and all 11 native providers.

# Telugu release retest · 20 December 2026

The [release retest](TELUGU-RETEST.md) covers all 150 Telugu titles,
O.M: Operation Mole, and the provider traces for the 49 earlier misses.

# Source selection and seeking · 20 December 2026

The ranking checks in `tests/RankingChecks.java` cover a slow UHD response
from a provider marked HD, stale prefetch and refresh results, audio hints,
duplicate URLs, independent mirror hosts, unsupported audio, DASH, and
seekable versus non-seekable alternatives. Ten consecutive runs passed,
each shuffling the candidate order 500 times. The TV suite in
`tests/run.sh` also passed. The mobile Java checks and site tests passed.
The separate mobile navigation test failed at the profile focus assertion
on line 74, including on an unchanged checkout of b83885a.

A temporary test runner on a Sony BRAVIA VU31 loaded the TV APK's resolver,
device decoder checks and Media3 classes without replacing the running app.
For direct files it used the app's range reader and the Media3 extractor's
seek map, seeking first to half the duration and then to one sixth. It
required a video sample within 30 seconds of each target. For HLS it
parsed the highest-width variant and read segments at two positions.

- Operation Mole returned 3840×2160 HEVC with a Telugu E-AC-3 six-channel
  track. All three runs read samples at 5310 and 1770 seconds.
- RRR, Interstellar and Parasite returned 4K direct streams. Both jumps
  succeeded on each of two runs.
- Sita Ramam returned 4K, 1080p and 4K in successive runs with Telugu
  audio. Both jumps worked at each resolution.
- The Matrix returned 3840×1600 HLS. The playlist was complete and both
  segment requests returned HTTP 206 at 4087 and 1355 seconds.

The last run used TV APK SHA-256
`39cc5c38acc2188d8aff0249de8a4198be71533944a0702f4de130862dbc810d`
and repeated Operation Mole, Sita Ramam and The Matrix. The other runs
were during development. These checks test source selection, track
metadata and random access. They do not establish uninterrupted playback,
identify spoken dialogue, or exercise the on-screen remote controls.

# TV movie sources · 19 December 2026

The TV app has ten enabled movie providers. Auto Scraper, HungrySturdy,
NuviBox and Kydra Web use the existing Stremio adapter in the second search
stage. Their movie requests require an IMDb ID. The resolver may finish
before every server responds. A provider's maximum quality describes its
capability and does not guarantee that resolution for any particular title.

Run `bash tests/run.sh` from the TV project, then run
`java -cp build/checks com.freedooom.tv.LiveSources` with FFmpeg on PATH.
The optional live test uses fixed movie identities, the app's staged resolver
and up to three ranked streams per title. It requires a decoded video frame.
It reports audio metadata and seek estimates separately. It does not verify
the spoken language, full playback, catalog search UI or TV remote seeking.

The offline suite passed at 960, 1280, 1920 and 3840 pixels, including the
17 preferred audio options. One earlier run failed at the Next Episodes
assertion at 3840 pixels. The signed APK passed v2 and v3 verification.
The TV emulator exited with SIGSEGV twice during startup. No physical TV
was modified.

## Final live run

~~~
The Matrix requested English [English] streams=3 elapsed=3059
Auto Scraper · 4K · English · Seekable decoded=true
RRR requested Telugu [Hindi, Telugu] streams=26 elapsed=7858
Auto Scraper · 1080p · Telugu · Seekable decoded=true
Interstellar requested Hindi [Hindi, English] streams=6 elapsed=3125
HungrySturdy · 4K · Hindi · Seekable decoded=true
Sita Ramam requested Telugu [Hindi, Telugu] streams=7 elapsed=4341
HungrySturdy · 4K · Telugu · Seekable decoded=true
Parasite requested Korean [Hindi, Korean, Telugu, Tamil, Malayalam] streams=15 elapsed=6646
PlavioHD · 4K · Korean · Seekable decoded=true
~~~

## Discover and latest releases

Home and Discover replace the TMDB latest feed with five streaming catalogs:
Netflix and Prime India, Hotstar and Zee5, JioHotstar, Netflix and Prime
Video. Each catalog is cached separately for an hour, so a slow source
keeps its last list. Movies released within 180 days are ordered by
release date, and titles dated in the future are skipped. Cinemeta supplies
up to 16 missing dates for each India catalog on each refresh. The app
keeps known dates for 30 days and retries unknown dates daily.
In the three catalogs ordered by date added, a title without a release date
takes the position of the nearest dated title. The Netflix and Prime Video
catalogs are ranked by popularity, so their undated titles follow every
dated title.

Language pages list the current year's Wikipedia releases from newest to
oldest. They skip films released within 28 days, or 56 days for Hindi and
45 days for English, because those films are probably still only in
theaters.

On 19 December the live catalogs produced 80 recent movies. In the top 30,
A Deadly Affair (16 Dec) and Bad Day (11 Dec) came first, followed by John
Doe, Ramayana, Itllu Arjuna, Jailer 2 and Drishyam: The Conclusion.
The live Telugu page began with releases from 19 November. Hindi began
with releases from late October. These checks used Chromium, not the TV.

# Freedooom 2.0-alpha5: provider D-pad navigation

Version code 8. Signed local APK installed on Android TV emulator `emulator-5556`
(API 36). The physical BRAVIA was not changed. APK v2/v3 verification passed.
SHA-256: `323d72333473a97f87751f48c50761095c63c1623b3614d8fe5c73202dd47731`.

## Controls

Wait for the movie to load. Down requests settings, Up requests subtitles.
On the labeled 7Movies/7Shows layout, Down opens Quality and Up opens the
combined Audio & Subtitles sheet. Use Left/Right between its columns and
Up/Down within one column. Press OK to select the outlined item. Back closes
a recognized sheet, then returns to movie details. Hold OK for the pointer.
Optional shortcuts: Yellow or Audio Track requests audio, Green requests
quality, and Captions requests subtitles. Shortcuts can fall back to the
site's general menu. Track availability depends on the movie and server.

## Android TV checks (RRR)

- 7Movies: selected Hindi audio, then English subtitles using the D-pad and
  OK. The provider showed both checkmarks. This verifies the site's selection,
  not an independent audit of the audio language. On the final build, moved
  between Hindi and English, pressed OK, closed the sheet, and opened Quality
  with Down (Auto focused). Back twice returned to movie details.
- Catflix: confirmed Up focused Off inside Subtitles, not the page behind it.
  Down moved to Auto select. Back closed the sheet. Down from playback focused
  HQ Quality 1080p. Subtitles showed English; Audio Default was disabled.
  Restored Catflix as preferred and returned to Home.

## Coverage and limits

`PYTHON=/tmp/freedenv/bin/python ./tests/run.sh` passed: Java checks, 226
directory entries, navigation at 1280/1920/3840, delayed controls, split track
columns, custom controls, hidden panels, and cross-origin player navigation.
Each of the 21 generated movie URLs ran against the **same offline embedded
fixture** for audio, quality and subtitle tests. These are not 21 live passes.

`tests/live_remote.py` is an optional Chromium smoke test after `tests/run.sh`.
It reports visible focus, not successful playback or language changes.
Live observations during development with The Matrix:

- 7Movies, 7Shows, Sinya and Meowly showed focus in track or quality menus.
  A combined sheet can show only subtitles if no alternate audio is available.
- Watched and 4Movie exposed settings; shortcuts did not always land on
  the requested option. Watched disabled Audio and Quality on this stream.
- Cno and Cno Beta exposed settings intermittently. Cno focused Quality on
  a separate retry; the Audio button was disabled. Focus was not reliable.
- Catflix required onboarding in the fresh Chromium profile. CinemaOS 4
  did not handle Down in that run. Bingr and GreyBox returned HTTP 403.
- ArrowTV, ArrowTV 2, Cinezo, Sleepy, Basement, SnugTV, LE MOVIE, TaroFlix
  and AniCine did not expose a usable video in the final timed browser run.
  Their live controls remain unverified. A missing video in one run is not
  proof that the site is offline.

Embedded navigation requires WebView document-start script support. Sites
with custom drawing, inaccessible controls or different menus may still
require the pointer. No Freedooom playback overlay was added.

# Historical: Freedooom 2.0-alpha4: TV remote control

Android TV emulator (API 36), version code 7. No physical BRAVIA install or test.

- Used remote buttons only for the live checks. On Catflix, Down opened the site's settings for RRR. Down again focused Subtitles. OK opened the list. Navigated to English and selected an OpenSubtitles SRT; the site displayed its checkmark. On the final build, Up opened subtitles directly, Back closed that menu, and settings still showed English. English subtitle text appeared during playback.
- Down, OK, OK selected the site's 4K option. Android reported decoder raw size and crop 3840 x 2160, not evidence of the physical display output. Back from playback returned to Freedooom movie details.
- LE MOVIE: held OK, moved the green pointer with arrows and pressed OK on Watch Now. The provider's player opened. Back dismissed the pointer, then Back returned to details. Restored Catflix and returned to Home.
- `PYTHON=/tmp/freedenv/bin/python ./tests/run.sh` passed, including provider menu navigation, delayed mobile controls, and library navigation at 1280, 1920 and 3840. APK v2/v3 signatures verified. No crash buffer entries.
- Direct shortcuts depend on the site's controls and focus behavior. Touch-only controls may require hold-OK pointer mode. Not all sites, tracks or remote models were tested. No changes to provider selection.
- APK SHA-256 `7480deb1cde67ee68c85cdb26788249c326decae9922c6e37a1a888491da61f4`.

# Historical: Freedooom 2.0-alpha3: direct website playback

Android TV emulator (API 36), version code 6. No installation or test on the BRAVIA.

- Play opens the selected site's movie link, initially Catflix. Change site offers 21 configured links, not verified streams. No provider comparisons, injected player script or WebView stall timer. A missing movie ID can still require a metadata lookup. Each site handles its own source checks, playback and settings. The three open films retain their native player.
- `PYTHON=/tmp/freedenv/bin/python ./tests/run.sh` passed: Java URL checks across the 21 adapters, directory checks and Playwright at 1280, 1920 and 3840. Covered preferred site persistence across reload, simulated site failure, canceled metadata lookup and no comparison requests. The old bridge and stall timer are test fixtures only.
- On RRR the WebView took focus within 0.6 s of starting the remote command. Catflix performed its own verification. In one run the emulator logged `Opening catflix.mov` at 16:22:21.523 and video decoder creation at 16:22:33.431. This is not time to first frame. The first visit also prompted for language.
- Remote Menu enabled the pointer. With the pointer over the gear, OK revealed the controls and a second OK after they appeared opened Catflix settings. D-pad focus alone got stuck on Close. Pointer navigation opened Quality. Selecting 4K by device accessibility ref changed the Android codec raw size and crop to 3840 x 2160 at 16:23:58.617. The playback clock advanced from 2:01 to 2:10. This confirms stream dimensions, not physical 4K output, HDR or sustained performance.
- Back dismissed the pointer, then returned to RRR. Change site opened the correct LE MOVIE page. Back returned to details and then Home with the chosen site remembered. Restored Catflix and left the emulator on Home. No crash buffer entries. Not all sites, remotes or menus were tested.
- APK v2/v3 signature verified. SHA-256 `7693a0d15461b1779eef1e528bc140c95f0d4fe78947097ef1ed5c153d3c93ff`.

# Historical: Freedooom 2.0-alpha2 provider tests

Android TV emulator, API 36. The BRAVIA installation remains on 1.2.

- Providers lists 226 distinct HTTPS hosts including mirrors: 117 aggregators, 10 P-Stream forks, 50 dedicated and 49 multi-server entries. The directory is a packaged snapshot, not an assertion of availability. Third-party pages can block WebViews, require interaction or stop working. Manual browsing opens the selected host, not the native player. Back returns to the listing.
- 135 entries have a matching [FMHY grade](https://github.com/fmhy/FMHY/wiki/Stream-Site-Grading), including 67 with 18/18. An ungraded site is not a zero. Grades are site reviews, not per-film resolution, language or uptime claims. Unknown mirrors do not inherit scores.
- Only the 21 explicitly configured URL patterns in `MovieSources` are used for automatic title matching. An optional live Java smoke test with `603 'The Matrix'` matched 21 pages. This is **not** proof of 21 playable streams.
- Play checks up to four titles concurrently and compares at most two muted WebViews. Higher advancing video height ranks first, then FMHY grade, then directory order. The live FMHY ordering refresh runs off the playback path. The full comparison can take over a minute. Play best so far stops the remaining work. Completed successful results are cached in memory for five minutes (24 movies maximum); Recheck or a player failure invalidates the movie's entry.
- The WebView integrations have not been converted to native Media3 streams. Automatic selection can sample a lower adaptive rendition than is available later. Unknown resolutions remain selectable manually; they are not treated as proven fallback streams.

### Emulator evidence

- The full RRR run checked 21 sites and matched 19. Nine returned advancing video: LE MOVIE at 1080p; ArrowTV, Cinezo, 7Movies, TaroFlix, Sinya, ArrowTV 2 and 7Shows at 1008p; Bingr at 480p. Ten returned no measurement. LE MOVIE won, the clock advanced from 16.44 to 21.24 seconds after seeking, and reopening the film skipped the probes. About 89 seconds elapsed from first probe to selection. This is one run, not a startup guarantee.
- That run exposed focus stealing by background WebViews. After the focus fix, the first measured result was available about seven seconds after pressing Play. The D-pad retained focus on Play best so far while new probes opened. Pressing OK stopped comparison and started ArrowTV; the clock advanced at 1008p. Back restored source focus. The earlier cancellation test returned to the correct search result without a late launch.
- The final APK showed 21 automatic and 135 graded listings. Opened Atlantic manually from Graded and returned to the same focused row. Not all manual websites were tested. No crash entries were observed in the emulator crash buffer.
- Version 2.0-alpha2 (code 5), signed APK verified with v2/v3. SHA-256 `ced6e0c66cc2c132b8ba2fbbfc16f7a5999297e95874f2f945cdc8d6cae2d1fb`.

Run `tests/run.sh` with Python Playwright and Chromium. It covers score parsing and mirror exclusions, ranking, parallelism, cancellation, early selection, cache reuse, force refresh, directory navigation and the existing regression suite. To run the optional network check from the project directory:

```sh
javac --release 11 -d build/checks src/MovieSources.java tests/Providers.java
java -cp build/checks com.freedooom.tv.Providers 603 'The Matrix'
```

To refresh the directory, generate a candidate, review the host and grade changes, then update `assets/providers.json` and rerun tests. This does not create new playback adapters.

```sh
curl -fsSL https://fmhy.net/video -o build/video.html
curl -fsSL https://raw.githubusercontent.com/wiki/fmhy/FMHY/Stream-Site-Grading.md -o build/grading.md
python3 providers.py build/video.html build/grading.md > build/providers-graded.json
diff -u assets/providers.json build/providers-graded.json
```

# Freedooom 2.0-alpha1 test report

December 13, 2026. Tested on Freedooom_TV (Android TV 16, API 36, 1080p). The BRAVIA remains on 1.2. The alpha uses the same application ID and signing key, so installing it replaces the previous version.

## Native player

The Open movies shelf uses licensed open films with explicit media URLs. Matching IMDb or TMDB IDs from search or the watchlist use the same path. Only IDs from the packaged registry can open the native player. Other films retain the five web integrations. "Check web sources" allows a manual alternative, not automatic migration of a stream between sites.

| Gate | Observed result |
| --- | --- |
| DASH | Sintel rendered a 1280 x 546 first frame and displayed the Blender opening. Tears of Steel rendered 1680 x 750 with English AAC. |
| 4K-width decode | On the signed alpha, selected Sintel's 3840 x 1636 widescreen track. Media3 reported a 3840 x 1636 frame before and after seeking to 145 seconds. Playback advanced to 153.524 seconds. The emulator displays at 1920 x 1080; this verifies decoding, not 4K output. The BRAVIA reports 3840 x 2160 at 60 Hz; on-TV playback and HDR remain untested. |
| HLS | Big Buck Bunny started at 848 x 480 on Auto. After choosing 1920 x 1080 and seeking, the decoder rendered 1920 x 1080 at 99.019 seconds. Buffered video can take time to change quality. |
| Audio | The multilingual DASH test presented five languages. Media3 reported English then German AAC input; playback resumed at 4.755 seconds. This verifies decoder selection, not speaker output. |
| Subtitles | French text appeared over the test video, and Off deselected it. Only text cues are rendered; bitmap captions and advanced positioning are not implemented. |
| Timeline | Confirmed pause, preview, OK seek, cancellation without seeking, and resume. An end-of-stream test sought to 59 seconds of a 60-second clip, stopped at 60.017 and accepted replay from zero. |
| Speed and screen | At 2x the clock advanced from 22.701 to 45.954 seconds in 11.626 seconds. Verified Fit and Zoom visually and exercised Stretch. |
| Continue watching | Caught a stale WebView save after immediate restart. Now uses Android preferences. After an immediate relaunch the UI and player both resumed Sintel at 41 seconds. Start over began at zero. Positions within five seconds of either end are not retained. |
| Stream failure | A controlled 404 initially left a black screen. After separating error recovery from the buffering timer, the failing stream released and returned to details with Play focused. |
| Final APK | Sintel resumed from a seek to 103 seconds, rendered 1920 x 818 and delivered an English subtitle cue at 107.253 seconds. All three open movies appeared in Continue watching after relaunch. |
| Existing web playback | RRR matched four sites. ArrowTV won a three-way 1008p tie, the seek to 17 seconds took effect, playback passed 20 seconds, and the web audio menu still worked. Back returned to the selected site. |

## Reproduce

- `./build.sh` builds and verifies `build/freedooom.apk`. Version code 4; SHA-256 `a6decb7d65bf4da8f6775df268c72f872f4c5af4333e23d477cc6a6a35bd59b2`. Requires JDK, SDK 35, Build Tools 35.0.0, Python, unzip and curl. The initial build fetches pinned Media3 1.6.1 and related artifacts.
- `./build.sh --test-streams` creates `build/freedooom-test.apk` with additional test-only entries on Open movies: Shaka Angel One for language changes, an intentionally unavailable stream and Apple BipBop HLS. Install only on a test device; reinstall the normal build afterwards. These were interactive checks across incremental builds, not automated Android instrumentation.
- `PYTHON=/tmp/freedenv/bin/python tests/run.sh` passed Java and Chromium checks at 720p, 1080p and 4K, including resume state, focus recovery, web source sorting, offline navigation and the embedded-player bridge. Substitute a Python environment with Playwright if needed.
- Native playback is not yet validated on the physical BRAVIA, through a full movie, or on every supported Android version. Native multi-provider matching, cross-provider language switching, persistent language preferences and automatic failover between equivalent native streams remain unverified and unimplemented.

## Earlier 1.2 results

## Playback controls and comparison

- Press Left or Right to preview a time. Holding accelerates. OK commits a single absolute seek; Back cancels. Outside preview mode OK toggles playback. Down opens Audio, Subtitles, Quality and Site pointer. In pointer mode arrows move, OK clicks and Back exits.
- All five integrations are checked even if FMHY lists only some. The app opens matching players one at a time, muted, for up to 12 seconds each. This uses extra bandwidth and may add up to a minute. Only an advancing movie-length video contributes a resolution. Higher measured video height ranks first; ties use directory order. An unknown result is not a failed title match. If nothing can be measured, the app waits for manual selection.
- With RRR on the emulator, ArrowTV, Cinezo and 7Movies each returned 1008p. Catflix was unknown on an earlier run and returned 720p on the final run. ArrowTV won the tie after about 32 seconds of comparison. Its quality menu calls the 1920 x 1008 video 1080p. This samples playback, not the theoretical maximum, bitrate, HDR or audio fidelity. Adaptive quality can change after startup.
- On the final emulator build, two Right presses followed by OK issued one seek to 24 seconds. The next logged position was 24.09. After choosing 1080p and English subtitles with the D-pad, the provider's own settings confirmed both selections. This provider exposed only one audio track, so switching languages was tested only with the fixture. Back restored focus to ArrowTV.
- The signed APK (SHA-256 `9375ccb1561571b5f89f21ffd50610606d04b5e6264f6a675a5370c985f2917d`) was installed on the Sony BRAVIA and verified as version 1.2, code 3. Playback of this version was tested on the emulator, not the physical TV.
- Regression tests check 720p versus 1080p versus unknown, and manual selection if all measurements are unknown. A cross-origin Chromium fixture exercises absolute seeking, audio, subtitle selection and disabling, and switching quality with simulated HLS tracks. The live site adapter depends on the provider's settings layout; the pointer is available when no options can be read.

## Earlier 1.1 results

Tested on December 13, 2026. The Android 16 virtual device Freedooom_TV uses Android TV API 36, x86_64 and 1920 × 1080. The app is installed alongside other apps under com.freedooom.tv. The package targets API 34 and requires API 26 or newer. It is signed with a local development key. Keep build/debug.keystore to install compatible updates.

## Android TV observations across builds

| Check | Result |
| --- | --- |
| Installation and launch | APK installed and launched. Android SDK tools verified v2 and v3 signatures and the Leanback launcher entry. |
| D-pad | Traversed poster rows, returned to the hero and header, moved to Languages, selected Telugu and returned to the previously focused tile. |
| Back navigation | Fixed an earlier bug where Search results remained above Home. Confirmed the corrected transition on the TV. |
| Live discovery | Trending artwork loaded. Latest Releases returned 20 movies. Action returned 50, then loaded more titles via the D-pad. |
| Language browsing | First pages included 18 Telugu, 22 Hindi, 16 Tamil and 13 Malayalam titles, including bundled favorites. Counts change as feeds refresh. |
| Search | Entered Matrix with the automation text input. Results included the 1999 movie, sequels and related titles. |
| My list | Added The Matrix, found it after reinstalling over the existing app, then removed it and verified the empty state. |
| Movie matching | The Matrix returned matching pages for ArrowTV, Cinezo, 7Movies, Catflix and Sleepy. RRR returned four matches. |
| Playback | The first Matrix attempt stalled at zero. A repeat reached three seconds on ArrowTV. RRR reached its opening frames. Selecting Cinezo manually for The Matrix advanced its timer. Back restored focus to Cinezo. |
| Crash check | No com.freedooom.tv entries in the emulator crash log at the end of the run. |

## Follow-up testing

Final APK: version code 2, SHA-256 `317ee3dd4f91e70bcb5433c7264764e7b737f2cb6464730e71450e3f42791352`. Verified v2/v3 signatures and installed over the existing app. The TV returned 18 Telugu films after refresh and Back restored focus to Telugu. On RRR, Select paused, Right sought from 2.27 to 12.27 seconds, the position held for 65 samples without switching providers, and Left returned to 2.27. Back restored focus to ArrowTV.

- A second final-build RRR run paused at 10.44 seconds, sought to 20.44 and resumed to 30.47. Back twice returned to Home with Play focused. No app entries appeared in the crash buffer.
- All 13 language shelves displayed titles on the TV. The previous run captured live result counts for English, Telugu, Tamil, Malayalam, Kannada, Bengali, Korean, Japanese, Spanish and French. A visible title alone does not distinguish a live result from a saved or packaged one.
- RRR on ArrowTV advanced to 64.14 seconds before the final rebuild. Earlier remote checks held at 8.79 seconds, sought to 18.79 and back, then resumed. The Matrix advanced to 7.00 seconds on 7Movies. Catflix presented a language dialog and Sleepy showed a title page without a playback clock in the first 25 samples. Neither counts as confirmed playback.
- In a separate fault-injection build (`tests/failover-build.sh`), an empty iframe timed out after 30 samples. ArrowTV opened automatically and RRR advanced past six seconds. The normal APK does not include the forced stall. This test predates the final pause/resume fix.
- Fixed two reproduced failures: a failed resume after seeking could wait indefinitely, and a page of unmatched release titles could block later pages. A failed request with no results remains retryable.

## Offline regression tests

Run `tests/run.sh` with a JDK, Python with Playwright and system Chromium. Set `PYTHON` to the virtual environment interpreter if needed. Java assertions passed for startup and midstream stalls, media errors, pause, seek, failed resume, ended videos, title matching, directory order and allowed URLs. The browser suite intercepts requests with local assets and simulated network failures. All three viewport widths passed at 1280 × 720, 1920 × 1080 and 3840 × 2160. Checks cover initial focus, poster selection, saving a film, navigation, offline language fallback, returning Home, no source matches, offline search and uncaught page errors. A 1080p fixture also skips 12 wrong-year matches and reaches a valid 13th title. Only 1080p ran on Android TV.

## Coverage and limitations

- The 68 packaged films across 13 languages provide immediate browsing. Search and genre feeds use Cinemeta. Trending and latest releases use a public TMDB catalog add-on. No personal API key is included.
- The add-on's language endpoint returned HTTP 504 in testing. All language shelves now resolve annual Wikipedia film lists through Cinemeta using title and year. Some lists represent countries, not verified original languages. The catalog is incomplete. A movie's original language does not guarantee that audio track.
- The app refreshes lists when opened. FMHY refreshes provider order on demand at most hourly following success. New domains and site layouts require code updates. Provider pages and artwork are third-party content. Opening a player contacts the provider directly.
- Sources are ordered by directory position. Actual resolution, subtitle availability and audio quality are not ranked. Automatic switching handles main-page load errors, three consecutive media errors, 30 stalled startup samples or 45 stalled samples after progress. Sampling is roughly once per foreground second and depends on WebView responding. Use Back to try another match.
- Full films, physical TVs, playback in every language, every provider, subtitles and audio quality were not verified. The player uses third-party WebViews. There is no native resume history or episode browser.

## Rebuild

Run ./build.sh from this folder with Android SDK platform 35, build tools 35.0.0 and a JDK. The packaged assets are included. The optional catalog.py downloads starter artwork and metadata again and is not needed for a normal build.
