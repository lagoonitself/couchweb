# Telugu playback checks · 20 December 2026

**125 of 150 Telugu films** passed the desktop audio, video and seek checks, including 31 in 4K and 94 in the 1080p class. The first choice passed for 112. Nine needed another candidate, three needed a longer retry and one DASH source passed an independent FFmpeg check. These are samples of live files. They do not certify availability at another time, spoken dialogue, complete playback or the TV's speaker output.

**O.M: Operation Mole** was a separate Tamil-original control with Telugu requested. The first choice decoded 3840×2160 HEVC and six-channel Telugu-tagged E-AC-3. Video landed at 5,310 seconds and 1,770 seconds, with corresponding audio at 5,310.02 and 1,770.02 seconds.

[All 150 titles and O.M](tests/telugu-strict.csv) · [TV codec simulation](tests/telugu-strict-repeat.csv) · [All 594 provider checks](tests/telugu-provider-audit.csv) · [Earlier investigation](TELUGU-RETEST.md)

## What happened to the 49 empty searches

The original run captured no per-provider trace. [Earlier replays](tests/telugu-empty-diagnosis.csv) found timeouts on all 49 titles and a mix of endpoint failures, cooldowns and unsuccessful media probes. Results varied over time. These are the outcomes from the new full pass.

| Result | Earlier 49 | All 150 |
|---|---:|---:|
| Passed both jumps with Telugu audio | 35 | 125 |
| No HD candidate with seek support | 6 | 9 |
| HD candidates had different or unsupported audio | 2 | 4 |
| Could not verify a Telugu track during decoding | 5 | 8 |
| Could not open or decode | 1 | 1 |
| Runtime needs review | 0 | 3 |

All 150 returned candidates after a bounded search. Two of the original 49 were empty on the first pass. A second pass ran for 34 titles with no measured HD audio match, adding five titles to the eligible queue. Of the original 49, 41 reached that queue and 35 passed. Miss Shetty Mr Polishetty, Dear Comrade and Brochevarevarura were excluded because the decoded runtime differed from the catalog by more than the test tolerance.

## Repeat with a simulated TV codec profile

The [second full pass](tests/telugu-strict-repeat.csv) covered the same 150 titles in two batches of 73 and 77, plus O.M as a separate control. It used the simulated TV codec list, a longer read allowance for seeks and the revised multichannel preference. **123 of 150 passed**, including 37 in 4K and 86 in the 1080p class. The first choice passed for 114 and a backup passed for nine. No APK was installed on the BRAVIA.

| TV profile outcome | Earlier 49 | All 150 |
|---|---:|---:|
| PASS | 35 | 123 |
| No HD with seeking | 6 | 8 |
| No Telugu verified | 3 | 6 |
| Audio mismatch | 3 | 4 |
| Open or decode failed | 2 | 4 |
| Runtime review | 0 | 3 |
| Seeks incomplete | 0 | 2 |

Across the two full passes, 119 movies passed both times and 129 passed at least once. Results can change with host availability and codec support. Of the original 49, 34 passed both runs, one passed only the first and one passed only the second. The [targeted follow-up](tests/telugu-strict-followup.csv) repeated all 27 TV-profile misses in two batches. Keedaa Cola, Baahubali: The Beginning, Tillu Square and Sarileru Neekevvaru recovered. That brings the cumulative TV-profile result to **127 of 150**, including **38 in 4K** and 89 in the 1080p class. Among the original 49, 36 passed at least once with the TV profile. O.M passed again as a separate control. These retries do not replace earlier observations.

A further smoke test of the reusable runner found a 4K O.M candidate that exposed tracks but yielded no startup frames. The second source successfully decoded six-channel Telugu E-AC-3 at 3840×2160 at all three positions. RRR also passed in 4K with six-channel Telugu AC-3.

## Native provider audit

The audit independently queried all 11 native movie providers for the earlier 49 and five controls. Each row counts **titles**. The five status columns sum to 54. The last two columns count titles where at least one direct file had tagged Telugu audio, a range response and HD-class or UHD dimensions. They overlap and are measured before decoding. A provider returning an empty list may still have served a valid page. Adaptive playlists are excluded from the last two columns.

| Provider | Returned streams | Empty | Unverified | Timeout | Error | HD or better | 4K |
|---|---:|---:|---:|---:|---:|---:|---:|
| archive-direct | 22 | 32 | 0 | 0 | 0 | 9 | 2 |
| archive-index | 14 | 7 | 0 | 33 | 0 | 4 | 1 |
| auto-stremio | 0 | 0 | 0 | 37 | 17 | 0 | 0 |
| hdhub-stremio | 19 | 19 | 5 | 11 | 0 | 12 | 5 |
| hungrysturdy-stremio | 0 | 0 | 0 | 0 | 54 | 0 | 0 |
| kydra-stremio | 9 | 19 | 0 | 2 | 24 | 0 | 0 |
| lemovie-direct | 0 | 54 | 0 | 0 | 0 | 0 | 0 |
| nuvibox-stremio | 0 | 50 | 0 | 4 | 0 | 0 | 0 |
| plavio-stremio | 48 | 2 | 4 | 0 | 0 | 27 | 4 |
| vegaplay-direct | 0 | 54 | 0 | 0 | 0 | 0 | 0 |
| yastream-stremio | 9 | 31 | 14 | 0 | 0 | 0 | 0 |

An additional RRR endpoint check returned HTTP 402 from HungrySturdy and HTTP 429 from Auto and Kydra. The status codes describe that sample. Auto also returned candidates later. The audit covers the native movie providers configured in `assets/backends.json`. The separate manual website directory is outside its scope.

## Playback rules and test method

- Automatic native playback requires the requested language, a seekable timeline and at least 1080p-class video. A cinema crop such as 1920×800 counts. The exact rule is at least 1080 lines, or at least 1900 pixels wide and more than 720 lines. The latter allows small edge crops such as 1918×816. A 1280×720 file never qualifies.
- A direct file has to pass an offset read. An adaptive stream is labeled seek untested until the player inspects its timeline. Known language mismatches and unsupported audio are excluded. Unconfirmed tracks can only be prepared silently. The player checks the selected track, decoder language, dimensions and timeline before enabling playback. A wrong or absent language tag can still limit detection.
- When otherwise comparable, a primary multichannel track outranks commentary or a stereo alternative. The Audio list shows supported tracks, channel count and bitrate when known. The Sources list distinguishes active playback from listed quality. Input channel count describes the stream. Actual output depends on Android and the TV or receiver.
- Each run used the Java resolver with Telugu requested, four workers and a bounded follow-up search when needed. The initial run used desktop codec support. The repeat used the test codec profile without DTS or TrueHD. PyAV attempted up to four ranked candidates, decoding video and Telugu-tagged audio at startup, halfway through the runtime and back at one sixth. Both timestamps at each jump must be within 30 seconds of the target. The runtime check allows the greater of ten minutes or 12 percent of the catalog runtime. The first run used a seven-second read timeout and selected retries used 18 seconds. FFmpeg independently checked DASH manifests that PyAV could not open, using separate timestamped reads. CSV results contain no signed media URLs or request headers.
- The TV suite passed. Both builds passed Java playback and ranking checks, plus the separate 21-route site tests. The mobile navigation test still fails at the previously recorded profile focus assertion in `tests/navigation.py` line 74. Both APKs were built and signature-verified.

## Repeat a live check

From the TV app directory, run the local regression suite first. The optional network command below resolves O.M and RRR using the TV codec profile, samples up to four eligible sources per title and prints the actual timestamps. Substitute other IMDb IDs from the full CSV or use `--all` for the 150 titles and the separate control. The live command reports one PyAV pass. The audit, longer retries and independent FFmpeg checks in this report were separate diagnostics.

```sh
bash tests/run.sh
uv run --with av python3 tests/strict_playback.py tt34515768 tt8178634
```

The independent provider diagnostic accepts a headerless UTF-8 TSV with IMDb ID, TMDB ID, title, year, catalog minutes and original language. Run it after compiling the test suite.

```sh
java -cp build/checks com.freedooom.tv.ProviderAudit movies.tsv Telugu
```

## Provider recheck after installation

The [fresh provider audit](tests/telugu-server-recheck.csv) covers the 23 unresolved titles plus RRR, Kishkindhapuri and O.M. Every provider was queried independently for all 26, using the simulated TV audio decoder list and the strict HD floor. A seekable direct candidate means a successful file range check before decoding. Empty means the integration did not return a usable stream for the request.

- Plavio, HdHub, Archive Direct and Archive Index returned at least one direct HD candidate with supported Telugu audio and an offset read. Archive Index timed out nine times.
- Kydra and YaStream each returned streams for two titles. None qualified as direct seekable Telugu HD in this sample.
- Auto and HungrySturdy returned errors on all 26 requests each. LE MOVIE and VegaPlay returned empty results on every request. NuviBox returned 25 empty results and one timeout.

A separate ranking fix in the next build gives HD candidates priority during file inspection. A listing tagged Telugu 720p could previously consume a limited verification slot ahead of a 1080p listing with no language hint. The new regression test puts 12 such low-resolution listings ahead of the HD file and confirms the HD file gets checked first. A known non-seekable host no longer occupies a reserved UHD slot. Final video and audio checks still apply.

In the nine-title follow-up, O.M passed both jumps at 3840×2160 with Telugu E-AC-3 (six channels). Gaami started in 4K and on a 1920×804 backup but did not complete both jumps. Five previous HD misses returned no eligible stream. Bedurulanka 2012 timed out and Pelli Choopulu lacked sufficient verified playback information. The new order passed the TV suite and mobile ranking tests. No additional title was promoted to a pass.
