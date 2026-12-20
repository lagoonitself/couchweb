# Telugu playback checks · 20 December 2026

This is the initial run. See the [release retest](TELUGU-RETEST.md) for
the seek fix and the investigation of the 49 empty searches.

Freedooom returned 567 candidates across 101 of 150 distinct Telugu movie requests.
For 72 movies the first-ranked source decoded video and Telugu-tagged audio at
the start, halfway through, and after jumping back to one sixth of the runtime.
Four more movies passed on follow-up, bringing the total to 76 distinct titles.
O.M: Operation Mole was a separate Telugu dub test and is excluded from those counts.

## First search for each movie

| Result on the first-ranked source | Movies |
| --- | ---: |
| Telugu audio, video and both jumps worked | 72 |
| Telugu audio and video started, midpoint timed out | 2 |
| Audio and video decoded without a Telugu track tag | 15 |
| Could not verify startup of both audio and video | 12 |
| Resolver returned no candidate | 49 |

Of the 72 passes, 10 were 4K, 52 were 1080p, 9 were 720p and one was SD.
Three of the 72 need an identity or edition check. Pushpa 2, Dear Comrade and
Brochevarevarura differed from catalog runtime by more than both 10 minutes
and 12%. Excluding those leaves 69 first-search passes with plausible runtimes.

## Where the app missed 4K

**Sarangapani Jathakam** exposed a false “No seek” result. The resolver ranked
a 1920×800 Telugu source first. It put a 3840×1600 Telugu source in tenth
place because its seek flag was false. Both files decoded successfully.
With a longer timeout, the tenth source decoded six-channel Telugu E-AC-3
and landed at 3984 and 1328 seconds. The app's own 128-byte midpoint check
then succeeded on the same link in 1243, 1597 and 1131 ms. A fresh search
returned 4K first from a different provider and both jumps worked.

The resolver ranked a verified, seekable 4K Telugu source first in all 12
searches where it recognized one. The source check can still misclassify a
working link. A single failed midpoint request can produce the same false
flag as a server that cannot seek. The exact reason for the original failure
was not logged. A useful next change would distinguish an inconclusive
request from a confirmed refusal and recheck promising UHD candidates.

I opened all eight lower-ranked 4K candidates across the five movies where
a lower resolution came first. Both Hanu Man files, both Biker files and
the Kalki 2898 AD file lacked a Telugu track tag. The two Raja Saab files
failed to open. Sarangapani Jathakam was the one confirmed missed upgrade.

## Follow-up checks

- Gaami and The Girlfriend passed both jumps on the same 4K links when
  the decoder had more time. The first probes timed out at the midpoint.
- Of 13 targeted repeat searches, Bimbisara and Karthikeya 2 added two
  passes after initially returning no source. RRR, Hanu Man and Sarangapani
  Jathakam passed again. The other eight repeats did not pass.
- **O.M: Operation Mole** returned 3840×2160 HEVC and six-channel Telugu
  E-AC-3. The video landed at 5310 and 1770 seconds, with audio within
  0.02 seconds of each video sample.

## How to read the evidence

[Movie results](tests/telugu-live.csv) has 150 first searches, one dub and
13 repeats. [Ranked candidates](tests/telugu-candidates.csv) includes each
returned option and four additional probes labelled `longer timeout`.
A blank probe result means that option was only ranked. Stream links and
request headers are omitted. The ranking issue column checks ordering against
the app's own flags. It cannot detect an incorrect flag. The expected app
action follows the TV activity's language checks. A language mismatch can
prompt the viewer before playback.

The test used the current TV Java resolver on a workstation with the project's
provider configuration, normal search deadlines, Telugu selected and subtitle
fetching disabled. Several searches ran concurrently. The movie list mixes
popular titles and smaller releases from 2005 through 2026. IDs and runtimes
came from the app catalog and Cinemeta. Each first search used a unique IMDb
and TMDB ID. The sample was chosen for coverage and cannot estimate catalog-wide
availability.

PyAV 19.1 decoded short samples from the first-ranked source wherever one
was returned. A jump passed when decoded audio and video timestamps were
both within 30 seconds of the target. The initial decoder used 10-second
open and 7-second read limits, with a 38-second process limit. Follow-up
probes used 18-second open and read limits and a 70-second process limit.
First-search results use the same chosen link when a probe was repeated,
including after fixing case-sensitive audio metadata handling. Samajavaragamana
needed a second sample of that link to verify the midpoint.

Language evidence comes from track metadata. No one listened to verify
dialogue or watched entire movies. Desktop codec support differs from the
BRAVIA, especially for DTS and TrueHD. The live TV player, remote, background
source refresh and automatic failover were outside this run. The TV and
staged APK were left unchanged.
