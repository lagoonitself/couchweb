# Telugu playback retest · 20 December 2026

The release resolver found 961 candidate streams across **133 of 150 films**.
The top pick decoded video and Telugu-tagged audio at all three positions for
**98 movies** on the first attempt. With more time on the same
links, that reached **108**, including **23 in 4K**.
O.M: Operation Mole was a separate dub check and passed in 4K.

[Every release result](tests/telugu-retest.csv) · [Diagnostics for the 49 empty searches](tests/telugu-empty-diagnosis.csv) · [Previous run](TELUGU-LIVE-TEST.md)

## What happened to the original 49?

The original run recorded final results without per-provider failures. Its exact
failure history cannot be reconstructed. The following observations come from
repeating the same IMDb and TMDB requests with Telugu selected.

- Replaying the unchanged resolver returned candidates for 31 movies. Eleven
  had confirmed Telugu metadata, 18 had unverified audio and two had a
  mismatch. Finding a link alone does not establish playback.
- All 49 replays had at least one listing timeout. Plavio timed out on 42,
  Archive Index on 32, HdHub on 23 and Auto on 12. These counts overlap.
  HungrySturdy failed 15 times and was in cooldown on 34 requests across the
  three workers. Some individual links returned HTTP 400, 403, 404, 410 or 429.
- Of the 18 empty replays, 16 had no direct file candidates in the provider
  traces. For Ninnu Kori and Ori Devuda..!, media probes reported success
  even though those providers returned zero usable results. A late probe
  cannot be assumed to carry the requested language.
- On the first patched run, seven of the 49 winners came from providers
  whose listings took over 7.5 seconds. Four of these winners passed both
  jumps on the first sample. Provider availability changed between runs, so
  the improvement cannot be attributed entirely to the patch.
- On the **release run**, 33 of the 49 returned candidates and 22 passed
  playback and seeking immediately. That reached 26 after longer decoder
  checks. All 16 empty results had a timeout, 15 had a provider failure
  and 5 had links that failed verification. The categories overlap.
- Across three patched searches, 40 of the 49 returned a candidate at least once.
  Nine returned none in all three searches, including 8 Vasantalu, Ante
  Sundharaniki, Attarintiki Daredi, C/o Kancharapalem, Fidaa, Manamey,
  Mazaka, The Great Pre-Wedding Show and Viswam.

## What changed

A transient range error gets a second attempt within the seek check. A timeout
or throttled response can remain **Seek unverified**. A single confirmed UHD
match that the server initially refused gets a delayed recheck within the
existing search deadline. A promotion requires an exact 206 range response
and all requested bytes. Confirmed playable audio and verified seeking take
priority over resolution. Playback evidence still overrides an earlier probe.

A timed-out movie listing gets one bounded retry. Expired links at any
resolution are removed when refreshing a stale listing. The provider returns
completed probes before the outer search deadline. Empty searches now show
provider timeouts, failures and unverified links when those counts are available.

## First-ranked results on the release resolver

| Result | Movies |
| --- | ---: |
| Telugu audio, video and both jumps | 98 |
| Telugu started but both jumps could not be verified | 9 |
| Audio and video started without a Telugu track tag | 9 |
| Could not verify startup | 17 |
| No candidate | 17 |

The first-attempt passes included 19 in 4K, 62 in 1080p, 15 in 720p and
2 in SD. The release ranked verified seekable 4K Telugu first on all
22 searches where it recognized that combination. This audit uses the
resolver's own flags. It cannot detect every mislabeled file.
Bhamakalapam 2 accounts for the 23rd 4K pass. The resolver marked its
audio unverified and the decoder then found and played a Telugu-tagged track.

| Target | Decoded video | Midpoint | Backward jump |
| --- | --- | ---: | ---: |
| Sarangapani Jathakam | 3840×1600 | 3984.0 s | 1328.0 s |
| Kishkindhapuri | 3840×2160 | 3606.0 s | 1200.0 s |
| Gaami | 3840×2160 | 4191.0 s | 1395.0 s |
| The Girlfriend | 3840×2160 | 4128.33 s | 1377.17 s |
| O.M: Operation Mole | 3840×2160 | 5310.0 s | 1770.0 s |

All five had six-channel Telugu-tagged E-AC-3 audio. The original
Sarangapani Jathakam issue also occurred on Kishkindhapuri during testing.
Its initially rejected 4K file later returned the exact requested midpoint
bytes and decoded at both jumps. Both titles selected 4K in the release run.

## Test scope

The same desktop JVM and PyAV procedure as the previous run sampled the
first-ranked link at startup, halfway through and at one sixth of the runtime.
Both audio and video had to land within 30 seconds of each target. The main
pass used 10-second open and 7-second read limits with a 38-second process
limit. Eleven direct files with confirmed Telugu audio and a successful
range check were sampled again on the same URLs with limits of 18, 18 and
70 seconds. Ten passed. Baahubali 2 still could not verify startup.
The release run used two batches with disjoint IDs and concurrent lookups.
Concurrent traffic can affect provider timeouts. Track tags do not prove
spoken dialogue. Runtime differences over both 10 minutes and 12% need
review for Brochevarevarura and Pushpa 2. The desktop decoder may support
codecs the TV cannot play.
No full movie, TV remote control or on-device playback was tested in this run.

The TV suite passed. Both Android builds passed playback and ranking tests,
including five further runs per build. The mobile site test passed separately.
The existing mobile navigation assertion at tests/navigation.py line 74
still fails on profile focus. Both APKs passed signature verification.

TV APK SHA-256 `d7aad36c725904abea9b0db0013aa330ae00310d7c4e1174139bfaa805d2ba4b`
