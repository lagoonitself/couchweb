package com.freedooom.tv;

import java.util.Arrays;

public class Checks {
    public static void main(String[] args) throws Exception {
        PlaybackWatch watch = new PlaybackWatch();
        for (int i=0;i<29;i++) assert !watch.timedOut(-1,false,false,false);
        assert watch.timedOut(-1,false,false,false);
        watch = new PlaybackWatch();
        for (int i=0;i<29;i++) assert !watch.timedOut(0,true,false,false);
        assert watch.timedOut(0,true,false,false);
        watch = new PlaybackWatch();
        for (int i=0;i<600;i++) assert !watch.timedOut(i,false,false,false);
        watch.control("pause");
        for (int i=0;i<120;i++) assert !watch.timedOut(599,true,false,false);
        watch.control("forward");
        for (int i=0;i<120;i++) assert !watch.timedOut(609,true,false,false);
        watch.control("play");
        for(int i=0;i<44;i++) assert !watch.timedOut(609,false,false,false);
        assert watch.timedOut(609,false,false,false);
        watch = new PlaybackWatch();
        assert !watch.timedOut(0,false,false,false);
        assert !watch.timedOut(1,false,false,false);
        watch.control("pause");
        watch.control("forward");
        for(int i=0;i<90;i++) assert !watch.timedOut(11,true,false,false);
        watch.control("toggle");
        // A failed resume still reports paused, but must not hang forever.
        for(int i=0;i<44;i++) assert !watch.timedOut(11,true,false,false);
        assert watch.timedOut(11,true,false,false) : "Resume failed without fallback";
        watch = new PlaybackWatch();
        for (int i=0;i<2;i++) assert !watch.timedOut(0,true,false,true);
        assert watch.timedOut(0,true,false,true);
        watch = new PlaybackWatch();
        for (int i=0;i<70;i++) assert !watch.timedOut(10,true,true,false);
        assert MovieSources.watchUrl("Catflix","579974","RRR").equals("https://catflix.mov/media/tmdb-movie-579974-rrr");
        assert MovieSources.watchUrl("7Movies","603","The Matrix").equals("https://7movies.mn/movie/603/watch");
        assert MovieSources.watchUrl("Catflix","603&x","The Matrix").isEmpty();
        assert MovieSources.watchUrl("Unknown","603","The Matrix").isEmpty();
        for(String name:MovieSources.directory()){
            String url=MovieSources.watchUrl(name,"603","The Matrix");
            assert MovieSources.allowed(url) && MovieSources.adapter(url).equals(name) && url.contains("603"):name;
        }
        assert MovieSources.allowed("https://arrowtv.net/watch/movie/603");
        assert !MovieSources.allowed("https://arrowtv.net.example.com/watch/movie/603");
        assert !MovieSources.allowed("http://arrowtv.net/");
        assert MovieSources.match("Unknown","603","The Matrix").isEmpty();
        assert MovieSources.match("ArrowTV","123?","The Matrix").isEmpty();
        assert MovieSources.matches("<title>The Matrix (1999) — Watch</title>","The Matrix");
        assert MovieSources.matches("<title>Watch WALL·E (2008)</title>","WALL-E");
        assert !MovieSources.matches("<title>Itinerary</title>","It");
        assert !MovieSources.matches("<title>Offline</title>","RRR");
        var ranked=MovieSources.rank("<a href=\"https://sleepy.lat/\"><a href=\"https://arrowtv.net/\"><a href=\"https://sleepy.lat/\"><a href=\"https://bingr.st/home\">");
        assert ranked.subList(0,3).equals(Arrays.asList("Sleepy","ArrowTV","Bingr"));
        assert ranked.size()==MovieSources.rank("").size() && ranked.containsAll(MovieSources.rank(""));
        assert MovieSources.adapter("https://watched.cx/").equals("Watched");
        assert MovieSources.adapter("https://watched.cx.invalid/").isEmpty();
        assert MovieSources.allowed("https://sinya.st/m/the-matrix-603?w=1");
        assert !MovieSources.allowed("https://streamwatch.online/");
        assert !MovieSources.rank("<a href=\"https://example.org/\">").contains("example.org");
        assert MovieSources.match("7Shows","603","  ").isEmpty();
        // StreamSniffer URL filtering, HLS master playlist parsing, and Telugu language scoring
        assert StreamSniffer.isStreamCandidate("https://cdn.example.com/hls/master.m3u8?token=abc");
        assert StreamSniffer.isStreamCandidate("https://cdn.example.com/video/movie.mp4");
        assert !StreamSniffer.isStreamCandidate("https://cdn.example.com/hls/seg001.ts");
        assert !StreamSniffer.isStreamCandidate("https://doubleclick.net/ads/preroll.mp4");
        assert !StreamSniffer.isStreamCandidate("https://cdn.example.com/subs/telugu.vtt");
        assert "te".equals(StreamSniffer.isoCode("Telugu"));
        assert StreamSniffer.matchesLanguage("Telugu (te)", "Telugu");
        assert StreamSniffer.matchesLanguage("te", "Telugu");
        assert !StreamSniffer.matchesLanguage("Tamil (ta)", "Telugu");
        String hlsTelugu1080 = "#EXTM3U\n"
            + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",LANGUAGE=\"ta\",NAME=\"Tamil\"\n"
            + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",LANGUAGE=\"te\",NAME=\"Telugu\"\n"
            + "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",LANGUAGE=\"en\",NAME=\"English\"\n"
            + "#EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,AUDIO=\"a\"\n1080.m3u8\n";
        String hlsTamil4k = "#EXTM3U\n"
            + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",LANGUAGE=\"ta\",NAME=\"Tamil\"\n"
            + "#EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=3840x2160,AUDIO=\"a\"\n2160.m3u8\n";
        var infoTe = StreamSniffer.parsePlaylist("https://a.invalid/master.m3u8", null, hlsTelugu1080);
        var infoTa = StreamSniffer.parsePlaylist("https://b.invalid/master.m3u8", null, hlsTamil4k);
        assert infoTe != null && infoTe.maxHeight == 1080 && infoTe.hasAudioLanguage("Telugu") && "1080p".equals(infoTe.qualityLabel());
        assert infoTa != null && infoTa.maxHeight == 2160 && !infoTa.hasAudioLanguage("Telugu") && "4K".equals(infoTa.qualityLabel());
        assert infoTe.score("Telugu") > infoTa.score("Telugu") : "Preferred language stream must outrank higher-res non-matching stream";
        assert infoTa.score("Original") > infoTe.score("Original") : "Higher resolution must win when no preferred language is set";
        assert StreamSniffer.isSubtitleCandidate("https://sub.wyzie.ru/c/telugu_01.vtt");
        assert StreamSniffer.isSubtitleCandidate("https://cdn.example.com/captions/en.srt?v=2");
        assert !StreamSniffer.isSubtitleCandidate("https://cdn.example.com/sprites/thumbnails.vtt");
        var subTe = StreamSniffer.parseSubtitleUrl("https://sub.wyzie.ru/c/telugu_01.vtt");
        assert subTe != null && "te".equals(subTe.language) && "Telugu".equals(subTe.label) && "text/vtt".equals(subTe.mimeType);
        var subEn = StreamSniffer.parseSubtitleUrl("https://cdn.example.com/captions/en.srt");
        assert subEn != null && "en".equals(subEn.language) && "English".equals(subEn.label) && "application/x-subrip".equals(subEn.mimeType);
        // Header normalization (case-insensitive + real UA fallback), URL height/language inference, and site badges
        java.util.Map<String, String> rawHeaders = new java.util.LinkedHashMap<>();
        rawHeaders.put("referer", "https://catflix.mov/");
        rawHeaders.put("origin", "https://catflix.mov");
        var norm = StreamSniffer.normalizeHeaders(rawHeaders, "https://fallback.invalid/", "Mozilla/5.0 TV", "sid=1");
        assert "https://catflix.mov/".equals(norm.get("Referer")) && "https://catflix.mov".equals(norm.get("Origin"))
            && "Mozilla/5.0 TV".equals(norm.get("User-Agent")) && "sid=1".equals(norm.get("Cookie"));
        assert StreamSniffer.inferHeightFromUrl("https://totallyacdn.fun/aws/hls/257752/video_2160p.m3u8?sign=x") == 2160;
        var variant4k = StreamSniffer.parsePlaylist("https://totallyacdn.fun/aws/hls/257752/video_2160p.m3u8?sign=x", norm, "#EXTM3U\n#EXT-X-TARGETDURATION:6\nseg0.ts\n");
        assert variant4k != null && variant4k.is4K() && "4K".equals(variant4k.qualityLabel());
        var tagged = infoTa.withSite("Catflix", "https://catflix.mov/media/tmdb-movie-603-the-matrix");
        assert "4K · Tamil · Seek untested".equals(tagged.displayBadge("Original")) : tagged.displayBadge("Original");
        assert !tagged.displayBadge("Original").contains("Catflix") && !tagged.sourceLabel("Tamil", "Tamil").contains("Catflix");
        var hindiUrlInfo = StreamSniffer.parsePlaylist("https://img1.fcxmb.com/myhls/6yue/The_Matrix_Hindi/index_266.m3u8", norm, "#EXTM3U\n#EXT-X-TARGETDURATION:6\nseg0.ts\n");
        assert hindiUrlInfo != null && hindiUrlInfo.hasAudioLanguage("Hindi");
        assert StreamSniffer.isStreamCandidate("https://sinya.st/api/c?t=Qsef8RQIcmPSWNxM9U_whxRB2BSsF_bPs&one=1");
        assert StreamSniffer.isStreamCandidate("https://wren5-5-253-86-137.sslip.io/proxy?u=eHZmOY_n4cn_UqmO3tm047YF08DWaR1cBPd3");
        assert !StreamSniffer.isStreamCandidate("https://sinya.st/api/c?t=w_Au01KwhEQwbn43&n=0");
        // Verify disguised 64-byte PNG prefix before MPEG-TS (0x47 every 188 bytes) is stripped cleanly
        byte[] fakePngTs = new byte[64 + 188 * 3];
        fakePngTs[0] = (byte) 0x89; fakePngTs[1] = 0x50; fakePngTs[2] = 0x4E; fakePngTs[3] = 0x47;
        fakePngTs[4] = 0x0D; fakePngTs[5] = 0x0A; fakePngTs[6] = 0x1A; fakePngTs[7] = 0x0A;
        fakePngTs[64] = 0x47; fakePngTs[64 + 188] = 0x47; fakePngTs[64 + 376] = 0x47;
        assert StreamSniffer.findDisguisedMediaOffset(fakePngTs, fakePngTs.length) == 64;
        byte[] cleanTs = new byte[188 * 2];
        cleanTs[0] = 0x47; cleanTs[188] = 0x47;
        assert StreamSniffer.findDisguisedMediaOffset(cleanTs, cleanTs.length) == 0;
        // Word-boundary language matching: must not false-positive on substrings like "High" or "Text" or "Tagalog"
        assert !StreamSniffer.matchesLanguage("Audio High", "Hindi");
        assert !StreamSniffer.matchesLanguage("Stereo Text", "Telugu");
        assert !StreamSniffer.matchesLanguage("Tagalog", "Tamil");
        assert StreamSniffer.matchesLanguage("Orion · Telugu", "Telugu");
        assert StreamSniffer.matchesLanguage("Bangla", "Bengali");
        assert StreamSniffer.matchesLanguage("te-IN", "Telugu");
        // Audio-only and subtitle-only m3u8 playlists must be rejected as video streams
        assert !StreamSniffer.isStreamCandidate("https://maple6.darkbright6.top/p/abc/audio_telugu.m3u8");
        assert !StreamSniffer.isStreamCandidate("https://maple6.darkbright6.top/p/abc/subtitles_en.m3u8");
        assert !StreamSniffer.isStreamCandidate("https://embed.lemovie.site/playlist/movie/579974/audio_0.m3u8?token=x");
        assert !StreamSniffer.isStreamCandidate("https://embed.lemovie.site/playlist/movie/579974/subs_en.m3u8?token=x");
        assert StreamSniffer.parsePlaylist("https://cdn.invalid/sub.m3u8", null,
            "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nseg0.vtt\n") == null;
        // CinemaScope widescreen 4K (3840x1600) and 1080p (1920x800) must classify properly
        String kalki4k = "#EXTM3U\n"
            + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"Telugu\",DEFAULT=YES,URI=\"audio_telugu.m3u8\"\n"
            + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"Tamil\",DEFAULT=NO,URI=\"audio_tamil.m3u8\"\n"
            + "#EXT-X-STREAM-INF:BANDWIDTH=16179250,RESOLUTION=3840x1600,AUDIO=\"audio\"\nvideo_2160.m3u8\n";
        var infoKalki = StreamSniffer.parsePlaylist("https://maple6.invalid/index.m3u8", null, kalki4k);
        assert infoKalki != null && infoKalki.is4K() && "4K".equals(infoKalki.qualityLabel())
            && infoKalki.hasAudioLanguage("Telugu") && infoKalki.hasAudioLanguage("Tamil") && !infoKalki.hasAudioLanguage("Hindi");
        String scope1080 = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x800\nv.m3u8\n";
        var infoScope1080 = StreamSniffer.parsePlaylist("https://c.invalid/m.m3u8", null, scope1080);
        assert infoScope1080 != null && !infoScope1080.is4K() && "1080p".equals(infoScope1080.qualityLabel());
        // Cross-site ranking & fallback:
        // 1. Play Best (Original): 4K beats 1080p; wrong-language dub (Hindi for English film) is penalized below Original/unlabeled
        var matrixHindi1080 = StreamSniffer.parsePlaylist("https://img1.invalid/The_Matrix_Hindi/index.m3u8", null,
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\nv.m3u8\n").withSite("7Movies", "https://7movies.mn/movie/603/watch");
        var matrixUnlabeled1080 = StreamSniffer.parsePlaylist("https://cdn.invalid/matrix/master.m3u8", null,
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\nv.m3u8\n").withSite("Sinya", "https://sinya.st/m/the-matrix-603?w=1");
        var matrix4k = StreamSniffer.parsePlaylist("https://cat.invalid/matrix/master.m3u8", null,
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=16000000,RESOLUTION=3840x2160\nv.m3u8\n").withSite("Catflix", "https://catflix.mov/media/tmdb-movie-603-the-matrix");
        var rankOrig = StreamSniffer.rankStreams(Arrays.asList(matrixHindi1080, matrixUnlabeled1080, matrix4k), "Original", "English");
        assert rankOrig.streams.get(0).siteName.equals("Catflix") : "4K must beat 1080p";
        assert rankOrig.streams.get(1).siteName.equals("Sinya") : "Unlabeled original must beat known Hindi dub for English movie";
        assert rankOrig.streams.get(2).siteName.equals("7Movies") : "Wrong-language dub must rank last for Original";
        assert !rankOrig.languageFallback;
        // 2. Requested audio (Telugu) available at 1080p vs non-Telugu at 4K -> 1080p Telugu must win!
        var rankTe = StreamSniffer.rankStreams(Arrays.asList(infoTa.withSite("Catflix", ""), infoTe.withSite("LE MOVIE", "")), "Telugu", "Telugu");
        assert rankTe.streams.get(0).siteName.equals("LE MOVIE") && !rankTe.languageFallback;
        // 3. Requested audio (Hindi) NOT available anywhere -> must flag languageFallback & pick Original (Telugu) 4K over Tamil 4K!
        var rrr4kTe = infoKalki.withSite("7Movies", "");
        var rrr4kTa = infoTa.withSite("Other", "");
        var rankFallback = StreamSniffer.rankStreams(Arrays.asList(rrr4kTa, rrr4kTe), "Hindi", "Telugu");
        assert rankFallback.languageFallback : "Missing requested language must flag fallback";
        assert rankFallback.streams.get(0).siteName.equals("7Movies") : "Fallback must prefer Original language (Telugu) at highest quality";
        // "Original (und)" must not be penalized as a wrong dub, and must classify as UNVERIFIED (never CONFIRMED)
        StreamSniffer.StreamInfo undOrig = new StreamSniffer.StreamInfo(
            "https://cinezo.invalid/m.m3u8", null, 1920, 1080, 4000000, true,
            Arrays.asList("Original (und)"), java.util.Collections.emptyList(), "Cinezo", "", true);
        assert !undOrig.isWrongDub("Telugu");
        assert undOrig.audioEvidence("Original", "Telugu") == StreamSniffer.AudioEvidence.UNVERIFIED;

        // Sita Ramam audio-first guarantee: confirmed 720p Telugu MUST outrank unlabeled 4K AND Tamil 4K for Original (orig=Telugu)
        StreamSniffer.StreamInfo sitaTelugu720 = new StreamSniffer.StreamInfo(
            "https://embed.lemovie.site/sita/master.m3u8", null, 1280, 720, 2200000, true,
            Arrays.asList("Telugu"), java.util.Collections.emptyList(), "LE MOVIE", "", true);
        StreamSniffer.StreamInfo sitaUnlabeled4k = new StreamSniffer.StreamInfo(
            "https://cdn.invalid/sita/4k.m3u8", null, 3840, 2160, 16000000, true,
            java.util.Collections.emptyList(), java.util.Collections.emptyList(), "Unlabeled", "", true);
        StreamSniffer.StreamInfo sitaTamil4k = infoTa.withSite("WrongDub", "");
        var rankSita = StreamSniffer.rankStreams(Arrays.asList(sitaTamil4k, sitaUnlabeled4k, sitaTelugu720), "Original", "Telugu");
        assert "LE MOVIE".equals(rankSita.streams.get(0).siteName) : "Confirmed Telugu 720p must beat unlabeled 4K & Tamil 4K";
        assert rankSita.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED;
        assert sitaTamil4k.audioEvidence("Original", "Telugu") == StreamSniffer.AudioEvidence.MISMATCH;

        // Evidence-merging deduplication: late language + height metadata for same URL must merge, never drop
        StreamSniffer.StreamInfo bare = new StreamSniffer.StreamInfo(
            "https://cdn.invalid/shared/master.m3u8", null, 0, 720, 0, true,
            java.util.Collections.emptyList(), java.util.Collections.emptyList(), "Mirror", "", true);
        StreamSniffer.StreamInfo lateMeta = new StreamSniffer.StreamInfo(
            "https://cdn.invalid/shared/master.m3u8", null, 3840, 2160, 14000000, true,
            Arrays.asList("Telugu", "Hindi"), Arrays.asList("English"), "Mirror", "", true);
        var mergedRank = StreamSniffer.rankStreams(Arrays.asList(bare, lateMeta), "Telugu", "Telugu");
        assert mergedRank.streams.size() == 1
            && mergedRank.streams.get(0).is4K()
            && mergedRank.streams.get(0).hasAudioLanguage("Telugu")
            && mergedRank.streams.get(0).hasAudioLanguage("Hindi")
            && mergedRank.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED;

        // Resolution & multi-audio parsing from Stremio release titles (must not confuse "1080p.DS4K" with 4K!)
        assert StreamSniffer.inferHeightFromText("Pushpa.2021.1080p.DS4K.WEB-DL.Hindi.5.1-Telugu.5.1.mkv") == 1080;
        assert StreamSniffer.inferHeightFromText("RRR 2022 MoviesHunt 2160p | 4K · Hindi, Telugu") == 2160;
        assert StreamSniffer.inferHeightFromText("The Matrix UHD HDR") == 2160;
        var multiLangs = StreamSniffer.extractLanguagesFromText("Sita.Ramam.2022.1080p.WEB-DL.Multi.Audio · Hindi, Tamil, Telugu");
        assert multiLangs.contains("Hindi") && multiLangs.contains("Tamil") && multiLangs.contains("Telugu");
        var shortMulti = StreamSniffer.extractLanguagesFromText("[DSM] RRR Multi Auds [Tel + Tam + Kan + Mal + Hin] 4K HEVC");
        assert shortMulti.contains("Telugu") && shortMulti.contains("Tamil") && shortMulti.contains("Kannada")
            && shortMulti.contains("Malayalam") && shortMulti.contains("Hindi");
        assert StreamSniffer.extractLanguagesFromText("Audio High Stereo Text").isEmpty();

        // Direct media byte probe checks (Matroska EBML, MP4 ftyp, HLS, DASH, rejecting HTML/JSON)
        byte[] mkvHead = new byte[] { 0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x01, 0x00, 0x00, 0x00 };
        byte[] mp4Head = new byte[] { 0x00, 0x00, 0x00, 0x20, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm' };
        byte[] htmlHead = "<!DOCTYPE html><html><body>403</body></html>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assert StreamSniffer.isPlayableDirectMedia(mkvHead, mkvHead.length, "video/matroska");
        assert StreamSniffer.isPlayableDirectMedia(mp4Head, mp4Head.length, "application/octet-stream");
        assert !StreamSniffer.isPlayableDirectMedia(htmlHead, htmlHead.length, "text/html");
        assert StreamSniffer.isDash("https://cdn.invalid/stream/manifest.mpd?t=1");

        // Matroska EBML Tracks header parser: verifies 3840x2160 video + audio-only TrackType=2 (tam, tel), never leaking subtitle TrackType=17 (eng)
        byte[] syntheticMkv = new byte[] {
            0x16, 0x54, (byte) 0xAE, 0x6B, (byte) (0x80 | 45),
            // Track 1: Video 3840x2160 (TrackType=1, Video: PixelWidth=0x0F00, PixelHeight=0x0870)
            (byte) 0xAE, (byte) (0x80 | 13),
                (byte) 0x83, (byte) 0x81, 0x01,
                (byte) 0xE0, (byte) (0x80 | 8), (byte) 0xB0, (byte) 0x82, 0x0F, 0x00, (byte) 0xBA, (byte) 0x82, 0x08, 0x70,
            // Track 2: Audio Tamil (TrackType=2, Language="tam")
            (byte) 0xAE, (byte) (0x80 | 10),
                (byte) 0x83, (byte) 0x81, 0x02,
                0x22, (byte) 0xB5, (byte) 0x9C, (byte) 0x83, 't', 'a', 'm',
            // Track 3: Audio Telugu (TrackType=2, Language="tel")
            (byte) 0xAE, (byte) (0x80 | 10),
                (byte) 0x83, (byte) 0x81, 0x02,
                0x22, (byte) 0xB5, (byte) 0x9C, (byte) 0x83, 't', 'e', 'l',
            // Track 4: Subtitle English (TrackType=17, Language="eng") — must NOT appear in audioLanguages
            (byte) 0xAE, (byte) (0x80 | 10),
                (byte) 0x83, (byte) 0x81, 0x11,
                0x22, (byte) 0xB5, (byte) 0x9C, (byte) 0x83, 'e', 'n', 'g'
        };
        // Recalculate exact outer Tracks payload length (15 + 12 + 12 + 12 = 51)
        syntheticMkv[4] = (byte) (0x80 | 51);
        StreamSniffer.MkvMeta parsedMkv = StreamSniffer.parseMatroskaTracks(syntheticMkv, syntheticMkv.length);
        assert parsedMkv != null && parsedMkv.width == 3840 && parsedMkv.height == 2160
            && parsedMkv.audioLanguages.equals(Arrays.asList("Tamil", "Telugu"))
            && parsedMkv.subtitleLanguages.equals(Arrays.asList("English"))
            : "MKV header parser must read 4K + audio-only tracks without leaking subtitles";

        // Canonical MediaIdentity: One Piece 1999 anime vs One Piece 2023 live action stay 100% isolated
        MediaIdentity opAnime = new MediaIdentity("series", "tt0388629", "37854", "One Piece", "1999", "", 1, 12, "Japanese", "Original");
        MediaIdentity opLive = new MediaIdentity("series", "tt11737520", "111110", "One Piece", "2023", "", 1, 1, "English", "Original");
        assert !opAnime.canonicalTitleId().equals(opLive.canonicalTitleId());
        assert "series:tt0388629:s1e12".equals(opAnime.progressKey());
        assert "series:tt11737520:s1e1".equals(opLive.progressKey());
        assert "tt0388629:1:12".equals(opAnime.stremioId());
        assert "tt11737520:1:1".equals(opLive.stremioId());
        MediaIdentity sitaId = new MediaIdentity("movie", "tt20850406", "894803", "Sita Ramam", "2022", "", 0, 0, "Telugu", "Original");
        assert "movie:tt20850406".equals(sitaId.progressKey()) && "tmdb:894803".equals(sitaId.legacyMovieKey());

        // ProviderHealth circuit breaker: empty clears streak; 5 failures trip 2-min cooldown; dead URLs & mislabel flags expire cleanly
        final long[] now = new long[] { 1_000_000L };
        ProviderHealth health = new ProviderHealth(() -> now[0]);
        for (int i = 0; i < 4; i++) health.recordFailure("p1");
        assert !health.isInCooldown("p1") && health.consecutiveFailures("p1") == 4;
        health.recordEmpty("p1", 120L);
        assert health.consecutiveFailures("p1") == 0 && !health.isInCooldown("p1");
        for (int i = 0; i < 5; i++) health.recordFailure("p1");
        assert health.isInCooldown("p1");
        now[0] += ProviderHealth.PROVIDER_COOLDOWN_MS + 1L;
        assert !health.isInCooldown("p1");
        health.markUrlDead("https://dead.invalid/1.mkv");
        assert health.isUrlDead("https://dead.invalid/1.mkv");
        health.flagMislabeledAudio("tt20850406", "https://bad.invalid/tamil.m3u8");
        assert health.isMislabeledAudio("tt20850406", "https://bad.invalid/tamil.m3u8");
        health.rememberWinner(sitaId.rememberedKey(), "lemovie-direct");
        health.setManualAudioOverride("tt20850406", "Telugu");
        ProviderHealth restored = new ProviderHealth(() -> now[0]);
        restored.loadRemembered(health.serializeRemembered());
        restored.loadManualAudio(health.serializeManualAudio());
        assert "lemovie-direct".equals(restored.rememberedProvider(sitaId.rememberedKey()));
        assert "Telugu".equals(restored.manualAudioOverride("tt20850406"));

        // Packaged assets/backends.json validation + Stremio/VegaPlay/ArchiveDirect/OpenSubtitles/Wikidata/TVMaze parsers
        String backendsJson = java.nio.file.Files.readString(java.nio.file.Path.of("assets/backends.json"));
        var specs = StreamBackend.loadSpecs(backendsJson);
        // HungrySturdy's host was disabled by its owner (HTTP 402), so ten listings remain.
        assert specs.stream().filter(sp -> sp.supports(sitaId)).map(sp -> sp.baseUrl).distinct().count() >= 10;
        assert specs.stream().filter(sp -> "archive-index".equals(sp.id)).allMatch(sp -> sp.listingTimeoutMs >= 15000);
        assert specs.stream().filter(sp -> "nuvibox-stremio".equals(sp.id)).allMatch(sp -> sp.baseUrl.contains("langs=all"));
        var partTwo = new MediaIdentity("movie", "tt1954470", "", "Gangs of Wasseypur: Part 2", "2012", "part2", 0, 0, "Hindi", "Original");
        assert specs.stream().filter(sp -> sp.supports(partTwo)).count() == 1;
        String archivePath = "https://archive.org/download/part-2/Gangs.of.Wasseypur.2012.Part";
        assert StreamBackend.StremioProvider.matchesArchiveFile(archivePath + "2.mkv", partTwo);
        assert !StreamBackend.StremioProvider.matchesArchiveFile(archivePath + "1.mkv", partTwo);
        assert !StreamBackend.StremioProvider.matchesArchiveFile(archivePath.replace("2012", "2021") + "2.mkv", partTwo);
        assert !StreamBackend.StremioProvider.matchesArchiveFile(archivePath.replace("archive.org", "example.org") + "2.mkv", partTwo);
        // Series episode guard on archive-index / archive-dz: exact match only, packs & wrong episodes rejected
        var bbEp1 = new MediaIdentity("series", "tt0903747", "1396", "Breaking Bad", "2008–2013", "", 1, 1, "English", "English");
        var bbNoYear = new MediaIdentity("series", "tt0903747", "1396", "Breaking Bad", "", "", 1, 1, "English", "English");
        assert StreamBackend.StremioProvider.matchesArchiveFile("https://archive.org/download/bb/Breaking.Bad.S01E01.Pilot.mkv", bbEp1);
        assert StreamBackend.StremioProvider.matchesArchiveFile("https://archive.org/download/bb/Breaking%20Bad%20-%20S01E01.mkv", bbNoYear);
        assert !StreamBackend.StremioProvider.matchesArchiveFile("https://archive.org/download/bb/Breaking.Bad.S01E02.mkv", bbEp1);
        assert !StreamBackend.StremioProvider.matchesArchiveFile("https://archive.org/download/bb/Breaking.Bad.S01E01-E06.mkv", bbEp1);
        assert !StreamBackend.StremioProvider.matchesArchiveFile("https://archive.org/download/bb/Better.Call.Saul.S01E01.mkv", bbEp1);
        assert !StreamBackend.StremioProvider.matchesArchiveFile("https://archive.org/download/bb/Breaking.Bad.Pilot.mkv", bbEp1);
        // OTA remote backends validation & fallback helpers
        assert StreamBackend.parseValidSpecs("not json").isEmpty();
        assert StreamBackend.parseValidSpecs("[]").isEmpty();
        assert StreamBackend.parseValidSpecs("[{\"id\":\"a\",\"type\":\"stremio\",\"baseUrl\":\"https://x.test\",\"enabled\":false}]").isEmpty();
        assert StreamBackend.parseValidSpecs("[{\"id\":\"a\",\"type\":\"stremio\",\"baseUrl\":\"http://insecure.test\",\"enabled\":true}]").isEmpty();
        assert StreamBackend.parseValidSpecs("[{\"id\":\"a\",\"type\":\"stremio\",\"baseUrl\":\"https://x.test\",\"mediaTypes\":[],\"idSchemes\":[\"imdb\"],\"enabled\":true}]").isEmpty();
        assert StreamBackend.parseValidSpecs("[{\"id\":\"a\",\"type\":\"stremio\",\"baseUrl\":\"https://x.test\",\"mediaTypes\":[\"movie\"],\"idSchemes\":[],\"enabled\":true}]").isEmpty();
        String validRemote = "[{\"id\":\"r\",\"name\":\"Remote\",\"type\":\"stremio\",\"baseUrl\":\"https://r.test\",\"mediaTypes\":[\"movie\"],\"idSchemes\":[\"imdb\"],\"enabled\":true}]";
        assert StreamBackend.parseValidSpecs(validRemote).size() == 1;
        assert backendsJson.equals(StreamBackend.resolveInitialBackendsJson("bad", backendsJson));
        assert validRemote.equals(StreamBackend.resolveInitialBackendsJson(validRemote, backendsJson));
        String bundledHash = StreamBackend.jsonFingerprint(backendsJson);
        assert !bundledHash.isEmpty() && bundledHash.equals(StreamBackend.jsonFingerprint(backendsJson));
        assert validRemote.equals(StreamBackend.resolveInitialBackendsJson(validRemote, bundledHash, backendsJson));
        assert backendsJson.equals(StreamBackend.resolveInitialBackendsJson(validRemote, "stale-hash", backendsJson));
        assert backendsJson.equals(StreamBackend.resolveInitialBackendsJson(validRemote, "", backendsJson));
        assert specs.stream().filter(sp -> "raptor-stremio".equals(sp.id) || "ako-stremio".equals(sp.id))
            .allMatch(sp -> sp.listingTimeoutMs >= 10000);
        assert StreamBackend.fetchRemoteBackends("http://insecure.test/backends.json") == null;
        assert StreamSniffer.isNoiseUrl("https://macdn.aoneroom.com/path/dummy.mp4");
        assert StreamBackend.buildProviders(specs).size() == specs.size();
        assert specs.stream().allMatch(sp -> sp.baseUrl.startsWith("https://"));
        assert specs.stream().anyMatch(sp -> "vegaplay".equals(sp.type) && sp.supports(sitaId));
        assert specs.stream().anyMatch(sp -> "archive-direct".equals(sp.type) && sp.supports(sitaId));
        assert specs.stream().anyMatch(sp -> sp.supports4K && sp.supports(sitaId));
        assert specs.stream().anyMatch(sp -> sp.supports(opAnime));

        // VegaPlay pa!~ base64url XOR decoding + multi-audio HLS parsing
        String sealKey = "test-key";
        String plainUrl = "https://cdn.example/master.m3u8";
        byte[] xored = new byte[plainUrl.length()];
        for (int i = 0; i < plainUrl.length(); i++) xored[i] = (byte) (plainUrl.charAt(i) ^ sealKey.charAt(i % sealKey.length()));
        String sealed = "pa!~" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(xored);
        assert plainUrl.equals(StreamBackend.VegaPlayProvider.decodeSealedUrl(sealed, sealKey));
        String vegaHtml = "<script>window.__PA_SEAL_KEY__=\"" + sealKey + "\";"
            + "window.__PA_PLAY__={\"streams\":[{\"label\":\"Server 1\",\"m3u8_url\":\"" + sealed + "\","
            + "\"qualities\":[{\"label\":\"1080p\",\"slug\":\"1080\"}],"
            + "\"languages\":[{\"name\":\"Telugu\",\"code\":\"te\"},{\"name\":\"Hindi\",\"code\":\"hi\"}]}]};</script>";
        var vegaParsed = StreamBackend.VegaPlayProvider.parseVegaPlayHtml(vegaHtml, "VegaPlay", java.util.Collections.emptyMap());
        assert vegaParsed.size() == 1 && plainUrl.equals(vegaParsed.get(0).url)
            && vegaParsed.get(0).heightHint == 1080
            && vegaParsed.get(0).audioLanguages.contains("Telugu")
            && vegaParsed.get(0).audioLanguages.contains("Hindi");
        // VegaPlay v2 pages ship empty m3u8_url fields plus a proof-of-work sealed patch list.
        {
            String salt = "0123456789abcdef";
            int nonce = 4321;
            var sha = java.security.MessageDigest.getInstance("SHA-256");
            String challenge = String.format("%064x", new java.math.BigInteger(1, sha.digest((salt + nonce).getBytes())));
            String patchJson = "[[[\"p\",\"streams\",0,\"m3u8_url\"],\"https://cdn.example/range/abc.html\"],"
                + "[[\"p\",\"rv\"],[\"https://mirror.example\"]]]";
            byte[] pt = patchJson.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] key = sha.digest((salt + ":" + nonce + ":" + StreamBackend.VegaPlayProvider.PATCH_SECRET).getBytes());
            for (int off = 0, ctr = 0; off < pt.length; off += 32, ctr++) {
                byte[] blk = java.util.Arrays.copyOf(key, 36);
                blk[32] = (byte) (ctr >>> 24); blk[33] = (byte) (ctr >>> 16); blk[34] = (byte) (ctr >>> 8); blk[35] = (byte) ctr;
                byte[] ks = sha.digest(blk);
                for (int i = 0; i < 32 && off + i < pt.length; i++) pt[off + i] ^= ks[i];
            }
            String sealedHtml = "<script>window.__PA_PLAY__={\"streams\":[{\"m3u8_url\":\"\",\"qualities\":[{\"label\":\"1080p\"}],"
                + "\"languages\":[{\"name\":\"Telugu\",\"code\":\"te\"}]}],"
                + "\"k\":{\"v\":2,\"s\":\"" + salt + "\",\"c\":\"" + challenge + "\",\"m\":150000,"
                + "\"b\":\"" + java.util.Base64.getEncoder().encodeToString(pt) + "\"}};</script>";
            var sealedParsed = StreamBackend.VegaPlayProvider.parseVegaPlayHtml(sealedHtml, "VegaPlay", java.util.Collections.emptyMap());
            assert sealedParsed.size() == 1 && "https://cdn.example/range/abc.html".equals(sealedParsed.get(0).url)
                && sealedParsed.get(0).audioLanguages.contains("Telugu") && sealedParsed.get(0).heightHint == 1080;
            // A wrong secret or tampered payload yields no candidate rather than garbage URLs.
            String tampered = sealedHtml.replace("\"m\":150000", "\"m\":10");
            assert StreamBackend.VegaPlayProvider.parseVegaPlayHtml(tampered, "VegaPlay", java.util.Collections.emptyMap()).isEmpty();
        }
        // LE MOVIE: PNG-wrapped, 0xA5-scrambled fMP4/TS; a bare PNG marks a missing segment.
        {
            var png = new java.io.ByteArrayOutputStream();
            png.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            png.write(new byte[]{0, 0, 0, 13, 'I', 'H', 'D', 'R', 0, 0, 2, (byte) 0x80, 0, 0, 2, (byte) 0x80, 8, 6, 0, 0, 0, 1, 2, 3, 4});
            png.write(new byte[]{0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82});
            byte[] wrapper = png.toByteArray();
            byte[] box = {0, 0, 0, 24, 's', 't', 'y', 'p', 'm', 's', 'd', 'h'};
            byte[] seg = java.util.Arrays.copyOf(wrapper, wrapper.length + box.length);
            for (int i = 0; i < box.length; i++) seg[wrapper.length + i] = (byte) (box[i] ^ 0xA5);
            assert StreamSniffer.findScrambledPayload(seg, seg.length, true) == wrapper.length;
            assert StreamSniffer.findScrambledPayload(wrapper, wrapper.length, true) == StreamSniffer.SCRAMBLED_EMPTY;
            assert StreamSniffer.findScrambledPayload(wrapper, wrapper.length, false) == 0;
            byte[] ts = new byte[wrapper.length + 400];
            System.arraycopy(wrapper, 0, ts, 0, wrapper.length);
            ts[wrapper.length] = (byte) (0x47 ^ 0xA5);
            ts[wrapper.length + 188] = (byte) (0x47 ^ 0xA5);
            assert StreamSniffer.findScrambledPayload(ts, ts.length, true) == wrapper.length;
            assert StreamSniffer.findScrambledPayload(box, box.length, true) == 0;
        }
        // Disguised .js master HLS playlist from VegaPlay must parse when allowDisguisedExtension=true
        String disguisedHls = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Tamil\",LANGUAGE=\"ta\"\n"
            + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Telugu\",LANGUAGE=\"te\"\n"
            + "#EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1920x804,AUDIO=\"a\"\nv.html\n";
        assert StreamSniffer.parsePlaylist("https://uprising.best/range/abc.js", java.util.Collections.emptyMap(), disguisedHls) == null;
        var disguisedParsed = StreamSniffer.parsePlaylist("https://uprising.best/range/abc.js", java.util.Collections.emptyMap(), disguisedHls, true);
        assert disguisedParsed != null && "1080p".equals(disguisedParsed.qualityLabel())
            && disguisedParsed.hasAudioLanguage("Tamil") && disguisedParsed.hasAudioLanguage("Telugu");

        // ArchiveDirect strict title/year/junk/runtime filtering & language ordering
        MediaIdentity pelliId = new MediaIdentity("movie", "tt5824826", "393841", "Pelli Choopulu", "2016", "", 0, 0, "Telugu", "Original");
        MediaIdentity jerseyId = new MediaIdentity("movie", "tt8948790", "588921", "Jersey", "2019", "", 0, 0, "Telugu", "Original");
        String archiveSearch = "{\"response\":{\"docs\":["
            + "{\"identifier\":\"pelli-choopulu-song-clip\",\"title\":\"Pelli Choopulu Video Song 2016\",\"year\":\"2016\"},"
            + "{\"identifier\":\"pelli-choopulu-hindi-dub\",\"title\":\"Pelli Choopulu 2016 Hindi Dubbed\",\"year\":\"2016\"},"
            + "{\"identifier\":\"pelli-choopulu-2016\",\"title\":\"Pelli Choopulu 2016\",\"year\":\"2016\"}"
            + "]}}";
        var pelliDocs = StreamBackend.ArchiveDirectProvider.selectArchiveDocs(archiveSearch, pelliId);
        assert pelliDocs.size() == 2 && "pelli-choopulu-2016".equals(pelliDocs.get(0).identifier)
            : "Song clip must be rejected and neutral/Telugu edition must outrank Hindi dub";

        String jerseyJunkSearch = "{\"response\":{\"docs\":["
            + "{\"identifier\":\"twitch-vod-v2058864844\",\"title\":\"Jersey stream highlight\",\"year\":\"2024\"},"
            + "{\"identifier\":\"unrelated-jersey-doc\",\"title\":\"Jersey Shore Memories\",\"year\":\"2011\"}"
            + "]}}";
        assert StreamBackend.ArchiveDirectProvider.selectArchiveDocs(jerseyJunkSearch, jerseyId).isEmpty()
            : "Single-word titles must reject Twitch VODs and wrong-year false positives";

        String archiveMeta = "{\"metadata\":{\"language\":\"\"},\"files\":["
            + "{\"name\":\"Pelli-Choopulu-2016.ia.mp4\",\"length\":\"7133\",\"size\":\"100000000\",\"height\":\"360\",\"width\":\"640\"},"
            + "{\"name\":\"trailer.mp4\",\"length\":\"140\",\"size\":\"15000000\",\"height\":\"720\",\"width\":\"1280\"},"
            + "{\"name\":\"Pelli-Choopulu-2016.mp4\",\"length\":\"7133.67\",\"size\":\"709937563\",\"height\":\"480\",\"width\":\"1080\"}"
            + "]}";
        var archiveFiles = StreamBackend.ArchiveDirectProvider.extractArchiveFiles(
            "https://archive.org", "pelli-choopulu-2016", archiveMeta, "Pelli Choopulu 2016", "Archive");
        assert archiveFiles.size() == 1
            && archiveFiles.get(0).url.equals("https://archive.org/download/pelli-choopulu-2016/Pelli-Choopulu-2016.mp4")
            && archiveFiles.get(0).audioLanguages.isEmpty() : "Missing metadata must stay unverified, never fabricated";

        String sampleStremio = "{\"streams\":["
            + "{\"name\":\"PenguPlay\",\"title\":\"You must sign in\",\"url\":\"https://pengu.uk/signin.mp4\"},"
            + "{\"name\":\"Donate\",\"title\":\"Support us\",\"externalUrl\":\"https://ko-fi.com/x\"},"
            + "{\"name\":\"Torrent\",\"infoHash\":\"abcdef123456\"},"
            + "{\"name\":\"VidSrc\",\"url\":\"https://vidsrc.xyz/embed/movie?imdb=tt0133093\"},"
            + "{\"name\":\"PlavioHD 2160p\",\"title\":\"RRR 2022 4K · Hindi, Telugu · 15.6 GB\","
            + "\"url\":\"https://video-downloads.googleusercontent.com/abc123\","
            + "\"behaviorHints\":{\"videoSize\":16750372454,\"proxyHeaders\":{\"request\":{\"Referer\":\"https://hd.plavio.site/\"}}}}"
            + "]}";
        var parsedStremio = StreamBackend.parseStremioStreams(sampleStremio, "PlavioHD");
        assert parsedStremio.size() == 1 : "Must filter signin/donate/torrent/embed and keep direct HTTPS only";
        assert parsedStremio.get(0).heightHint == 2160
            && parsedStremio.get(0).audioLanguages.contains("Telugu")
            && parsedStremio.get(0).audioLanguages.contains("Hindi")
            && "https://hd.plavio.site/".equals(parsedStremio.get(0).headers.get("Referer"));

        String signed = "https://example.org/film.mkv?X-Amz-Expires=18000&X-Amz-Date=20261219T102908Z&other=1";
        assert StreamBackend.StremioProvider.expirySeconds(signed)
            == java.time.Instant.parse("2026-12-19T15:29:08Z").getEpochSecond();
        assert StreamBackend.StremioProvider.expirySeconds(signed.replace("102908", "992908")) == Long.MAX_VALUE;
        assert StreamBackend.StremioProvider.expirySeconds("https://example.org/film.mkv") == Long.MAX_VALUE;
        String r2 = "https://bucket.r2.cloudflarestorage.com/";
        var mirrors = StreamBackend.parseStremioStreams("{\"streams\":["
            + "{\"name\":\"HdHub 2160p\",\"url\":\"" + r2 + "om-multi.mkv\"},"
            + "{\"name\":\"HdHub 2160p\",\"url\":\"" + r2 + "om-backup.mkv\"},"
            + "{\"name\":\"HdHub 1080p\",\"url\":\"" + r2 + "om-hd.mkv\"},"
            + "{\"name\":\"HdHub 720p\",\"url\":\"" + r2 + "om-720.mkv\"}]}", "HdHub");
        assert StreamBackend.StremioProvider.initialProbeCount(mirrors) == 3 : "Probe both UHD mirrors and one backup first";
        assert StreamBackend.StremioProvider.initialProbeCount(mirrors.subList(2, 4)) == 2;

        // Container truth beats lying Stremio text labels (e.g. Pushpa 4K labeled "Hindi, Telugu" when MKV header only has Hindi)
        StreamBackend.Spec dummySpec = new StreamBackend.Spec("plavio", "PlavioHD", "stremio", "https://hd.plavio.site", "",
            new java.util.LinkedHashSet<>(Arrays.asList("movie")),
            new java.util.LinkedHashSet<>(Arrays.asList("imdb")), 1, 1, true, true);
        StreamSniffer.StreamInfo mkvHindiOnly4k = new StreamSniffer.StreamInfo(
            "https://cdn.invalid/pushpa4k.mkv", java.util.Collections.emptyMap(), 3840, 1600, 0L, false,
            Arrays.asList("Hindi"), java.util.Collections.emptyList(), "", "", false, false, "", "", 0L);
        StreamBackend.RawStremioCandidate lyingTitle = new StreamBackend.RawStremioCandidate(
            "https://cdn.invalid/pushpa4k.mkv", java.util.Collections.emptyMap(), "PlavioHD",
            "4K · Hindi, Tamil, Telugu, Malayalam, Kannada · 12 GB", 2160,
            Arrays.asList("Hindi", "Tamil", "Telugu", "Malayalam", "Kannada"), 12_000_000_000L, java.util.Collections.emptyList());
        StreamSniffer.StreamInfo honest4k = StreamBackend.StremioProvider.mergeVerifiedWithHints(mkvHindiOnly4k, lyingTitle, dummySpec);
        assert honest4k.audioLanguages.equals(Arrays.asList("Hindi"))
            && honest4k.audioEvidence("Telugu", "Telugu") == StreamSniffer.AudioEvidence.MISMATCH
            : "Verified MKV container audio must never be overridden by lying provider title labels";

        assert StreamBackend.LeMovieProvider.isImageObfuscatedHeader(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a})
            && !StreamBackend.LeMovieProvider.isImageObfuscatedHeader(new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p'})
            : "Must detect PNG-obfuscated fMP4 init headers without rejecting valid MP4 ftyp boxes";

        assert StreamBackend.StremioProvider.isMovieJunkCandidate(new StreamBackend.RawStremioCandidate(
                "https://cdn.invalid/x.m3u8", java.util.Collections.emptyMap(), "Yastream", "Parasite S01E01 | 2 minutes | 720p",
                720, java.util.Collections.emptyList(), 0L, java.util.Collections.emptyList()))
            && !StreamBackend.StremioProvider.isMovieJunkCandidate(new StreamBackend.RawStremioCandidate(
                "https://cdn.invalid/y.mkv", java.util.Collections.emptyMap(), "PlavioHD", "Parasite 2019 2160p WEB-DL 4K",
                2160, java.util.Collections.emptyList(), 0L, java.util.Collections.emptyList()))
            : "Must filter S01E01 / 2-minute clip junk from movie streams";

        // kisskh (via Yastream) files every film as episode one with its running time.
        MediaIdentity busan = new MediaIdentity("movie", "tt5700672", "396535", "Train to Busan", "2016", "", 0, 0,
            "ko", "Original", 118);
        java.util.function.Function<String, StreamBackend.RawStremioCandidate> label = text ->
            new StreamBackend.RawStremioCandidate("https://cdn.invalid/e.m3u8", java.util.Collections.emptyMap(), "Yastream",
                text, 720, java.util.Collections.emptyList(), 0L, java.util.Collections.emptyList());
        assert !StreamBackend.StremioProvider.isMovieJunkCandidate(
            label.apply("Train to Busan S01E01 1 hours 58 minutes 1.54 GB | 720p"), busan)
            : "Episode one whose stated running time matches the film is the film";
        assert StreamBackend.StremioProvider.isMovieJunkCandidate(
            label.apply("Train to Busan S01E01 0 hours 45 minutes 0.5 GB | 720p"), busan)
            && StreamBackend.StremioProvider.isMovieJunkCandidate(
            label.apply("Train to Busan S01E02 1 hours 58 minutes | 720p"), busan)
            && StreamBackend.StremioProvider.isMovieJunkCandidate(
            label.apply("Train to Busan S01E01 1 hours 58 minutes trailer"), busan)
            && StreamBackend.StremioProvider.isMovieJunkCandidate(
            label.apply("Train to Busan S01E01 1 hours 58 minutes | 720p"), null)
            : "A different length, a later episode, a trailer or an unknown runtime stay rejected";
        assert StreamBackend.StremioProvider.isRateLimitListing(
            "{\"streams\":[{\"name\":\"yastream\\nRate Limit\",\"description\":\"Too Many Request\\nRetry after 625 minutes\",\"externalUrl\":\"https://x.invalid\"}]}")
            && !StreamBackend.StremioProvider.isRateLimitListing("{\"streams\":[]}")
            && !StreamBackend.StremioProvider.isRateLimitListing(
            "{\"streams\":[{\"name\":\"Rate Limit\"},{\"name\":\"1080p\",\"url\":\"https://cdn.invalid/a.mp4\"}]}")
            : "A rate-limit placeholder is a provider error, not an empty catalogue";

        assert StreamBackend.ArchiveDirectProvider.isWrongMovieFilename("Mirai (2025 ).mp4", "Little Hearts")
            && !StreamBackend.ArchiveDirectProvider.isWrongMovieFilename("Little Hearts (2025).mp4", "Little Hearts")
            && !StreamBackend.ArchiveDirectProvider.isWrongMovieFilename("D55_SCN.mp4", "Spirited Away")
            : "Must reject wrong movie files inside mislabeled Archive bundles while keeping matching/opaque filenames";

        assert "Nuvvu Naaku Nachav".equalsIgnoreCase(StreamBackend.ArchiveDirectProvider.relaxedTranslitQuery("Nuvvu Naaku Nachchav"))
            && StreamBackend.ArchiveDirectProvider.normalizeFuzzyTitle("Nuvvu Naaku Nachav 2001")
                .contains(StreamBackend.ArchiveDirectProvider.normalizeFuzzyTitle("Nuvvu Naaku Nachchav"))
            : "Must normalize Indian transliteration variants like Nachchav -> Nachav";

        String sampleSubs = "{\"subtitles\":["
            + "{\"url\":\"https://subs5.strem.io/en/1.srt\",\"lang\":\"eng\"},"
            + "{\"url\":\"https://subs5.strem.io/te/2.srt\",\"lang\":\"tel\"}"
            + "]}";
        var parsedSubs = StreamBackend.parseOpenSubtitles(sampleSubs, "Telugu", "Telugu");
        assert parsedSubs.size() == 2 && "en".equals(parsedSubs.get(0).language) && "te".equals(parsedSubs.get(1).language);
        assert "English".equals(MovieSources.parseTvMazeLanguage("{\"language\":\"English\"}"));
        assert "Telugu".equals(MovieSources.parseWikidataLanguage("{\"results\":{\"bindings\":[{\"langLabel\":{\"value\":\"Telugu\"}}]}}"));

        // BackendResolver staged 4K upgrade, warm remembered hit, and monotonic cancellation
        StreamBackend.Spec fast1080Spec = new StreamBackend.Spec(
            "fast-1080", "Fast1080", "lemovie", "https://fast.invalid", "",
            new java.util.LinkedHashSet<>(Arrays.asList("movie", "series")),
            new java.util.LinkedHashSet<>(Arrays.asList("tmdb", "imdb")), 0, 1, false, true);
        StreamBackend.Spec fast4kSpec = new StreamBackend.Spec(
            "fast-4k", "Fast4K", "stremio", "https://4k.invalid", "",
            new java.util.LinkedHashSet<>(Arrays.asList("movie", "series")),
            new java.util.LinkedHashSet<>(Arrays.asList("imdb")), 1, 1, true, true);
        StreamBackend.Provider p1080 = new StreamBackend.Provider() {
            public StreamBackend.Spec spec() { return fast1080Spec; }
            public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService pool) {
                return new StreamBackend.FetchResult("fast-1080", "Fast1080",
                    Arrays.asList(sitaTelugu720.withProvider("fast-1080", "Fast1080", "720p HLS", 0L)),
                    java.util.Collections.emptyList(), false, 20L);
            }
        };
        StreamBackend.Provider p4k = new StreamBackend.Provider() {
            public StreamBackend.Spec spec() { return fast4kSpec; }
            public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService pool) {
                try { Thread.sleep(80); } catch (InterruptedException ignored) {}
                StreamSniffer.StreamInfo s4k = new StreamSniffer.StreamInfo(
                    "https://4k.invalid/sita.mkv", null, 3840, 2160, 16000000, false,
                    Arrays.asList("Telugu", "Hindi"), java.util.Collections.emptyList(),
                    "Fast4K", "", false, false, "fast-4k", "4K Multi", 12_000_000_000L);
                return new StreamBackend.FetchResult("fast-4k", "Fast4K", Arrays.asList(s4k),
                    java.util.Collections.emptyList(), false, 80L);
            }
        };
        ProviderHealth testHealth = new ProviderHealth();
        BackendResolver mockResolver = new BackendResolver(
            Arrays.asList(p1080, p4k), testHealth, id -> java.util.Collections.emptyList(),
            120L, 40L, 250L, 2000L);
        java.util.concurrent.CountDownLatch latch1 = new java.util.concurrent.CountDownLatch(1);
        final BackendResolver.Outcome[] out1 = new BackendResolver.Outcome[1];
        mockResolver.start(sitaId, new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { out1[0] = o; latch1.countDown(); }
        });
        assert latch1.await(3, java.util.concurrent.TimeUnit.SECONDS);
        assert out1[0] != null && out1[0].streams.size() == 2 && out1[0].streams.get(0).is4K()
            && "fast-4k".equals(out1[0].streams.get(0).providerId) : "Cold race must pick verified 4K Telugu";

        // Container-verified 4K (MKV/MP4/HLS) must outrank unverified filename-only "4K" guesses
        StreamSniffer.StreamInfo unverified4k = new StreamSniffer.StreamInfo(
            "https://cdn.invalid/fake_4k_2160p.mp4", null, 0, 2160, 0, false,
            Arrays.asList("Telugu"), java.util.Collections.emptyList(),
            "Fake4K", "", false, false, "fake4k", "4K", 0L, false);
        StreamSniffer.StreamInfo verified4k = new StreamSniffer.StreamInfo(
            "https://cdn.invalid/real_4k.mkv", null, 3840, 1600, 0, false,
            Arrays.asList("Telugu"), java.util.Collections.emptyList(),
            "Real4K", "", false, false, "real4k", "4K", 0L, true);
        assert !unverified4k.isVerified4K() && verified4k.isVerified4K();
        var v4kRank = StreamSniffer.rankStreams(Arrays.asList(unverified4k, verified4k), "Original", "Telugu");
        assert verified4k.url.equals(v4kRank.streams.get(0).url)
            : "Container-verified 4K must strictly beat unverified filename 4K guesses";

        // Synthetic MP4 moov->trak parser: verifies 3840x2160 video tkhd + Telugu audio mdhd
        byte[] syntheticMp4 = buildSynthetic4kMp4("tel", 3840, 2160);
        StreamSniffer.MkvMeta parsedMp4 = StreamSniffer.parseMp4Meta(syntheticMp4, syntheticMp4.length);
        assert parsedMp4 != null && parsedMp4.width == 3840 && parsedMp4.height == 2160
            && parsedMp4.audioLanguages.equals(Arrays.asList("Telugu"))
            : "MP4 moov/trak parser must verify true 4K tkhd dimensions and mdhd audio language";

        // FFmpeg writes CRC-32 before TrackEntry. A SeekHead reference is not itself Tracks.
        byte[] mkv = buildMkvWithAudio(true, mkvAudioTrack("tel", "A_AAC"));
        byte[] crc = {(byte) 0xbf, (byte) 0x84, 0, 0, 0, 0};
        byte[] crcMkv = concat(concat(Arrays.copyOf(mkv, 27), crc), Arrays.copyOfRange(mkv, 27, mkv.length));
        crcMkv[26] += crc.length;
        var parsedCrc = StreamSniffer.parseMatroskaTracks(crcMkv, crcMkv.length);
        assert parsedCrc != null && parsedCrc.width == 3840 && parsedCrc.audioLanguages.equals(java.util.List.of("Telugu"));

        // A non-fast-start MP4 has a large media box between ftyp and moov.
        byte[] lateMoov = concat(concat(Arrays.copyOf(syntheticMp4,16), wrapBox("mdat",new byte[140000])),
            Arrays.copyOfRange(syntheticMp4,16,syntheticMp4.length));
        assert StreamSniffer.mp4MetadataOffset(lateMoov,65536,lateMoov.length) == 140024;
        assert StreamSniffer.mp4MetadataOffset(lateMoov,65536,100000) == -1;
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/file.mp4", ex -> {
            String[] range = ex.getRequestHeaders().getFirst("Range").substring(6).split("-");
            int start = Integer.parseInt(range[0]), end = Integer.parseInt(range[1]);
            ex.getResponseHeaders().set("Content-Range","bytes " + start + "-" + end + "/" + lateMoov.length);
            ex.sendResponseHeaders(206,end-start+1);
            try (var os = ex.getResponseBody()) { os.write(lateMoov,start,end-start+1); }
        });
        server.start();
        try {
            var late = StreamSniffer.inspect("http://127.0.0.1:" + server.getAddress().getPort() + "/file.mp4", null, false, 1500);
            assert late != null && late.idealFor("Telugu","Tamil");
        } finally { server.stop(0); }

        // Warm remembered 4K hit + predictive 0ms prefetch cache + strict 4K upgrade over remembered 1080p
        testHealth.rememberWinner(sitaId.rememberedKey(), "fast-4k");
        BackendResolver prefetchResolver = new BackendResolver(
            Arrays.asList(p1080, p4k), testHealth, id -> java.util.Collections.emptyList(),
            120L, 40L, 250L, 2000L);
        prefetchResolver.prefetch(sitaId);
        Thread.sleep(220);
        java.util.concurrent.CountDownLatch latch2 = new java.util.concurrent.CountDownLatch(1);
        final BackendResolver.Outcome[] out2 = new BackendResolver.Outcome[1];
        prefetchResolver.start(sitaId, new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { out2[0] = o; latch2.countDown(); }
        });
        assert latch2.await(3, java.util.concurrent.TimeUnit.SECONDS);
        assert out2[0] != null && out2[0].warmHit && out2[0].elapsedMs == 0L
            && out2[0].streams.get(0).isVerified4K()
            && "fast-4k".equals(out2[0].streams.get(0).providerId)
            : "Predictive detail-page prefetch must deliver verified 4K in 0ms on Play";

        // Even if 1080p was previously remembered, strict-4K-first must still race Stage-1 4K and pick verified 4K
        ProviderHealth health1080 = new ProviderHealth();
        health1080.rememberWinner(sitaId.rememberedKey(), "fast-1080");
        BackendResolver strict4kResolver = new BackendResolver(
            Arrays.asList(p1080, p4k), health1080, id -> java.util.Collections.emptyList(),
            120L, 40L, 250L, 2000L);
        java.util.concurrent.CountDownLatch latch3 = new java.util.concurrent.CountDownLatch(1);
        final BackendResolver.Outcome[] out3 = new BackendResolver.Outcome[1];
        strict4kResolver.start(sitaId, new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { out3[0] = o; latch3.countDown(); }
        });
        assert latch3.await(3, java.util.concurrent.TimeUnit.SECONDS);
        assert out3[0] != null && out3[0].streams.get(0).isVerified4K()
            && "fast-4k".equals(out3[0].streams.get(0).providerId)
            : "Strict 4K-first must never settle on 1080p while Stage-1 4K backend is still resolving";

        // ParallelRangeFetcher: real localhost HTTP 206 multi-connection assembly, seek, and HTTP 200 bypass
        verifyParallelRangeFetcher();

        // On-device ML RecommendationEngine: anti-slop gate, Empirical-Bayes, SGD logistic regression, negative learning, MMR, item-item similarity
        verifyRecommendationEngine();

        // Monotonic cancellation suppresses late completion callback
        java.util.concurrent.atomic.AtomicBoolean leakedCallback = new java.util.concurrent.atomic.AtomicBoolean(false);
        StreamBackend.Provider slowProvider = new StreamBackend.Provider() {
            public StreamBackend.Spec spec() { return fast4kSpec; }
            public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService pool) {
                try { Thread.sleep(250); } catch (InterruptedException ignored) {}
                return new StreamBackend.FetchResult("fast-4k", "Fast4K", Arrays.asList(sitaTelugu720),
                    java.util.Collections.emptyList(), false, 250L);
            }
        };
        BackendResolver cancelResolver = new BackendResolver(
            Arrays.asList(slowProvider), new ProviderHealth(), id -> java.util.Collections.emptyList(),
            100L, 40L, 100L, 1000L);
        long cancelledAttempt = cancelResolver.start(sitaId, new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { leakedCallback.set(true); }
        });
        cancelResolver.cancel(cancelledAttempt);
        Thread.sleep(320);
        assert !leakedCallback.get() : "Cancelled attempt must never fire onComplete";

        verifyWrongFilmGuard();
        verifyUndecodableAudio();
        verifyLargeFrontMoov();
        verifyConnectionCap();

        System.out.println("All playback, identity, audio-evidence, circuit-breaker, backend parser, 4K verification, parallel range, staged resolver, wrong-film and undecodable-audio checks passed");
    }

    /** Matroska TrackEntry for an audio track: TrackType=2, Language, CodecID. */
    private static byte[] mkvAudioTrack(String lang, String codecId) {
        return mkvAudioTrack(lang, codecId, 0);
    }

    private static byte[] mkvAudioTrack(String lang, String codecId, int channels) {
        byte[] l = lang.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] c = codecId.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        body.write(0x83); body.write(0x81); body.write(0x02);
        body.write(0x22); body.write(0xB5); body.write(0x9C); body.write(0x80 | l.length); body.write(l, 0, l.length);
        body.write(0x86); body.write(0x80 | c.length); body.write(c, 0, c.length);
        if (channels > 0) {
            body.write(0xE1); body.write(0x83); body.write(0x9F); body.write(0x81); body.write(channels);
        }
        byte[] b = body.toByteArray();
        return concat(new byte[] { (byte) 0xAE, (byte) (0x80 | b.length) }, b);
    }

    /** EBML header + Segment + Tracks(4K or 1080p video, then the given audio tracks). */
    private static byte[] buildMkvWithAudio(boolean uhd, byte[]... audioTracks) {
        byte[] video = { (byte) 0xAE, (byte) (0x80 | 13), (byte) 0x83, (byte) 0x81, 0x01,
            (byte) 0xE0, (byte) (0x80 | 8), (byte) 0xB0, (byte) 0x82, (byte) (uhd ? 0x0F : 0x07), (byte) (uhd ? 0x00 : 0x80),
            (byte) 0xBA, (byte) 0x82, (byte) (uhd ? 0x08 : 0x04), (byte) (uhd ? 0x70 : 0x38) };
        byte[] entries = video;
        for (byte[] t : audioTracks) entries = concat(entries, t);
        byte[] tracksHead = { 0x16, 0x54, (byte) 0xAE, 0x6B, 0x40, (byte) entries.length };
        byte[] ebml = { 0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, (byte) 0x84, 0x42, (byte) 0x82, (byte) 0x81, 'w' };
        byte[] segment = { 0x18, 0x53, (byte) 0x80, 0x67, 0x01, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF };
        return concat(concat(concat(ebml, segment), concat(tracksHead, entries)), new byte[2048]);
    }

    /** MP4 audio trak whose mdhd language and minf/stbl/stsd sample entry are given. */
    private static byte[] mp4AudioTrak(String iso639_2, String sampleEntry) {
        byte[] mdhd = new byte[32];
        putU32(mdhd, 0, 32); putFourCc(mdhd, 4, "mdhd");
        int packed = ((iso639_2.charAt(0) - 0x60) << 10) | ((iso639_2.charAt(1) - 0x60) << 5) | (iso639_2.charAt(2) - 0x60);
        mdhd[28] = (byte) ((packed >> 8) & 0xFF);
        mdhd[29] = (byte) (packed & 0xFF);
        byte[] hdlr = new byte[32];
        putU32(hdlr, 0, 32); putFourCc(hdlr, 4, "hdlr"); putFourCc(hdlr, 16, "soun");
        byte[] entry = new byte[36];
        putU32(entry, 0, 36); putFourCc(entry, 4, sampleEntry);
        byte[] stsd = wrapBox("stsd", concat(new byte[] { 0, 0, 0, 0, 0, 0, 0, 1 }, entry));
        byte[] minf = wrapBox("minf", wrapBox("stbl", stsd));
        return wrapBox("trak", wrapBox("mdia", concat(concat(mdhd, hdlr), minf)));
    }

    /**
     * Real case (2026-12-19): every 4K HdHub copy of The Odyssey (2026) carries Hindi/Tamil/Telugu E-AC-3 plus
     * English DTS-HD MA. The BRAVIA has no DTS decoder, so "English CONFIRMED" sources played Hindi.
     */
    private static void verifyUndecodableAudio() throws Exception {
        java.util.Set<String> tvDecoders = new java.util.HashSet<>(Arrays.asList(
            "audio/ac3", "audio/eac3", "audio/ac4", "audio/mp4a-latm", "audio/mpeg", "audio/opus", "audio/flac", "audio/vorbis"));
        StreamSniffer.AudioDecoderSupport bravia = mime -> tvDecoders.contains(mime.split(";")[0]);

        assert "audio/vnd.dts".equals(StreamSniffer.matroskaAudioMime("A_DTS"));
        assert "audio/true-hd".equals(StreamSniffer.matroskaAudioMime("A_TRUEHD"));
        assert "audio/mp4a-latm".equals(StreamSniffer.matroskaAudioMime("A_AAC/MPEG4/LC/SBR"));
        assert StreamSniffer.matroskaAudioMime("A_SOMETHING_NEW") == null;
        assert "DTS".equals(StreamSniffer.audioCodecName("audio/vnd.dts.hd;profile=lbr"));

        byte[] odyssey4k = buildMkvWithAudio(true, mkvAudioTrack("hin", "A_EAC3"), mkvAudioTrack("tam", "A_EAC3"),
            mkvAudioTrack("tel", "A_EAC3", 6), mkvAudioTrack("eng", "A_DTS"));
        byte[] odyssey1080 = buildMkvWithAudio(false, mkvAudioTrack("hin", "A_EAC3"), mkvAudioTrack("eng", "A_EAC3"));
        byte[] dtsOnly = buildMkvWithAudio(true, mkvAudioTrack("eng", "A_DTS"));
        byte[] twoEnglish = buildMkvWithAudio(true, mkvAudioTrack("eng", "A_TRUEHD"), mkvAudioTrack("eng", "A_AC3"));
        try {
            // Desktop (mpv decodes everything): nothing changes.
            StreamSniffer.setAudioDecoderSupport(null);
            StreamSniffer.MkvMeta all = StreamSniffer.parseMatroskaTracks(odyssey4k, odyssey4k.length);
            assert all.audioLanguages.equals(Arrays.asList("Hindi", "Tamil", "Telugu", "English")) && all.undecodableAudio.isEmpty();

            StreamSniffer.setAudioDecoderSupport(bravia);
            StreamSniffer.MkvMeta tv = StreamSniffer.parseMatroskaTracks(odyssey4k, odyssey4k.length);
            assert tv.width == 3840 && tv.audioLanguages.equals(Arrays.asList("Hindi", "Tamil", "Telugu"))
                && "DTS".equals(tv.undecodableAudio.get("English")) : "English DTS must not count as English on a TV without DTS";
            StreamSniffer.MkvMeta both = StreamSniffer.parseMatroskaTracks(twoEnglish, twoEnglish.length);
            assert both.audioLanguages.equals(Arrays.asList("English")) && both.undecodableAudio.isEmpty()
                : "A second, decodable English track keeps English playable";
            StreamSniffer.MkvMeta unknownCodec = StreamSniffer.parseMatroskaTracks(
                buildMkvWithAudio(true, mkvAudioTrack("eng", "A_SOMETHING_NEW")), 4096);
            assert unknownCodec.audioLanguages.equals(Arrays.asList("English")) : "An unidentified codec is not held against a track";

            byte[] mp4 = concat(new byte[] { 0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0 },
                wrapBox("moov", concat(mp4AudioTrak("hin", "ec-3"), mp4AudioTrak("eng", "dtsc"))));
            StreamSniffer.MkvMeta mp4Meta = StreamSniffer.parseMp4Meta(mp4, mp4.length);
            assert mp4Meta.audioLanguages.equals(Arrays.asList("Hindi")) && "DTS".equals(mp4Meta.undecodableAudio.get("English"))
                : "MP4 stsd sample entry must mark English DTS undecodable";

            // End to end through the prober, then ranking for an English viewer.
            com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            for (Object[] route : new Object[][] { { "/4k.mkv", odyssey4k }, { "/1080.mkv", odyssey1080 }, { "/dts.mkv", dtsOnly } }) {
                final byte[] body = (byte[]) route[1];
                srv.createContext((String) route[0], ex -> {
                    ex.getResponseHeaders().set("Content-Type", "video/x-matroska");
                    ex.getResponseHeaders().set("Content-Range", "bytes 0-" + (body.length - 1) + "/" + body.length);
                    ex.sendResponseHeaders(206, body.length);
                    try (java.io.OutputStream os = ex.getResponseBody()) { os.write(body); }
                });
            }
            srv.start();
            try {
                String base = "http://127.0.0.1:" + srv.getAddress().getPort();
                StreamSniffer.StreamInfo uhd = StreamSniffer.inspect(base + "/4k.mkv", null, false, 3000);
                StreamSniffer.StreamInfo fhd = StreamSniffer.inspect(base + "/1080.mkv", null, false, 3000);
                StreamSniffer.StreamInfo dts = StreamSniffer.inspect(base + "/dts.mkv", null, false, 3000);
                assert uhd != null && uhd.isVerified4K() && uhd.hasUndecodableAudio("English") && !uhd.hasAudioLanguage("English");
                assert fhd != null && !fhd.is4K() && fhd.hasAudioLanguage("English");
                assert uhd.audioTracks.get("Telugu").channels == 6;
                var relabeled = uhd.withProvider("remote", "Test", "", 0).withSeekable(true).withHints("English", 0);
                assert relabeled.sourceLabel("Telugu", "Tamil").contains("Telugu E-AC-3 6ch");
                assert relabeled.sourceLabel("Telugu", "Tamil").contains("English DTS unsupported");
                assert !relabeled.audioTracks.containsKey("English");
                byte[] multi = buildMkvWithAudio(false, mkvAudioTrack("tel", "A_AAC", 2), mkvAudioTrack("tel", "A_EAC3", 6));
                var parsed = StreamSniffer.parseMatroskaTracks(multi, multi.length);
                assert parsed.audioTracks.get("Telugu").channels == 6;
                assert parsed.audioTracks.get("Telugu").codec.equals("E-AC-3");
                assert uhd.audioEvidence("English", "English") == StreamSniffer.AudioEvidence.MISMATCH;
                assert uhd.audioEvidence("Original", "English") == StreamSniffer.AudioEvidence.MISMATCH;
                assert uhd.audioEvidence("Hindi", "English") == StreamSniffer.AudioEvidence.CONFIRMED;
                assert uhd.displayBadge("English").contains("Hindi +2") && uhd.displayBadge("English").contains("English is DTS")
                    : uhd.displayBadge("English");
                assert dts != null && dts.audioLanguages.isEmpty()
                    && dts.audioEvidence("English", "English") == StreamSniffer.AudioEvidence.MISMATCH;

                // The 2026-12-19 HdHub label said English; container truth must win over it.
                StreamBackend.Spec hdhub = new StreamBackend.Spec("hdhub", "HdHub", "stremio", "https://hdhub.invalid", "",
                    new java.util.LinkedHashSet<>(Arrays.asList("movie")),
                    new java.util.LinkedHashSet<>(Arrays.asList("imdb")), 3, 1, true, true);
                StreamBackend.RawStremioCandidate label = new StreamBackend.RawStremioCandidate(
                    dts.url, java.util.Collections.emptyMap(), "HdHub",
                    "The Odyssey (2026) IMAX 2160p [Hindi-Tamil-Telugu AMZN DDP 5.1 + English DTS-HD MA 5.1]", 2160,
                    Arrays.asList("Hindi", "Tamil", "Telugu", "English"), 53_300_544_143L, java.util.Collections.emptyList());
                StreamSniffer.StreamInfo mergedDts = StreamBackend.StremioProvider.mergeVerifiedWithHints(dts, label, hdhub);
                assert !mergedDts.hasAudioLanguage("English") && mergedDts.hasUndecodableAudio("English")
                    : "A title label must not turn an undecodable English track into English";
                assert !uhd.withHints("English", 0).hasAudioLanguage("English");
                assert !uhd.merge(uhd.withProvider("x", "Other", "", 0L)).hasAudioLanguage("English");
                StreamSniffer.StreamInfo hinted = new StreamSniffer.StreamInfo(uhd.url, null, 2160, 0L, false,
                    Arrays.asList("English"), java.util.Collections.emptyList());
                assert !uhd.merge(hinted).hasAudioLanguage("English") && !hinted.merge(uhd).hasAudioLanguage("English")
                    : "Same file: an English hint from another source cannot outvote the container";

                StreamSniffer.RankedResult ranked = StreamSniffer.rankStreams(Arrays.asList(uhd, dts, fhd), "English", "English");
                assert ranked.streams.get(0) == fhd && !ranked.languageFallback
                    && ranked.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED
                    : "A decodable English 1080p must beat a 4K whose English is DTS";
                StreamSniffer.RankedResult original = StreamSniffer.rankStreams(Arrays.asList(uhd, fhd), "Original", "English");
                assert original.streams.get(0) == fhd : "Original-language viewers get the playable English copy too";
                StreamSniffer.RankedResult hindi = StreamSniffer.rankStreams(Arrays.asList(fhd, uhd), "Hindi", "English");
                assert hindi.streams.get(0) == uhd : "Hindi viewers still get the 4K";

                StreamSniffer.setAudioDecoderSupport(null);
                StreamSniffer.StreamInfo desktop4k = StreamSniffer.inspect(base + "/4k.mkv", null, false, 3000);
                assert desktop4k.hasAudioLanguage("English")
                    && StreamSniffer.rankStreams(Arrays.asList(fhd, desktop4k), "English", "English").streams.get(0) == desktop4k
                    : "Where DTS decodes (desktop mpv), the 4K stays first";
            } finally {
                srv.stop(0);
            }
        } finally {
            StreamSniffer.setAudioDecoderSupport(null);
        }
    }

    /** Matroska header: EBML + Segment(unknown size) + SeekHead pointing at Info + Info(scale, duration, title) + Tracks(Telugu). */
    private static byte[] buildMkvWithInfo(String title, double durationMs) {
        java.io.ByteArrayOutputStream info = new java.io.ByteArrayOutputStream();
        info.write(0x2A); info.write(0xD7); info.write(0xB1); info.write(0x83); info.write(0x0F); info.write(0x42); info.write(0x40); // TimestampScale 1000000
        info.write(0x44); info.write(0x89); info.write(0x88); // Duration, 8-byte float
        long bits = Double.doubleToLongBits(durationMs);
        for (int i = 7; i >= 0; i--) info.write((int) ((bits >>> (i * 8)) & 0xFF));
        if (title != null) {
            byte[] t = title.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            info.write(0x7B); info.write(0xA9); info.write(0x80 | t.length);
            info.write(t, 0, t.length);
        }
        byte[] infoBody = info.toByteArray();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] ebml = { 0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, (byte) 0x84, 0x42, (byte) 0x82, (byte) 0x81, 'w' };
        out.write(ebml, 0, ebml.length);
        byte[] segment = { 0x18, 0x53, (byte) 0x80, 0x67, 0x01, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF };
        out.write(segment, 0, segment.length);
        // SeekHead > Seek > SeekID(0x1549A966) + SeekPosition: must not be mistaken for the Info element.
        byte[] seekHead = { 0x11, 0x4D, (byte) 0x9B, 0x74, (byte) 0x8E, 0x4D, (byte) 0xBB, (byte) 0x8B,
            0x53, (byte) 0xAB, (byte) 0x84, 0x15, 0x49, (byte) 0xA9, 0x66, 0x53, (byte) 0xAC, (byte) 0x81, 0x40 };
        out.write(seekHead, 0, seekHead.length);
        out.write(0x15); out.write(0x49); out.write(0xA9); out.write(0x66); out.write(0x80 | infoBody.length);
        out.write(infoBody, 0, infoBody.length);
        byte[] tracks = { 0x16, 0x54, (byte) 0xAE, 0x6B, (byte) 0x8C,
            (byte) 0xAE, (byte) 0x8A, (byte) 0x83, (byte) 0x81, 0x02, 0x22, (byte) 0xB5, (byte) 0x9C, (byte) 0x83, 't', 'e', 'l' };
        out.write(tracks, 0, tracks.length);
        byte[] pad = new byte[2048];
        out.write(pad, 0, pad.length);
        return out.toByteArray();
    }

    private static void verifyWrongFilmGuard() throws Exception {
        assert MediaIdentity.parseRuntimeMinutes("156 min") == 156;
        assert MediaIdentity.parseRuntimeMinutes("2h2min") == 122;
        assert MediaIdentity.parseRuntimeMinutes("2h 36m") == 156;
        assert MediaIdentity.parseRuntimeMinutes("2h") == 120;
        assert MediaIdentity.parseRuntimeMinutes("95") == 95;
        assert MediaIdentity.parseRuntimeMinutes("") == 0 && MediaIdentity.parseRuntimeMinutes(null) == 0;
        assert MediaIdentity.parseRuntimeMinutes("N/A") == 0 && MediaIdentity.parseRuntimeMinutes("3 min") == 0;

        MediaIdentity trouble = new MediaIdentity("movie", "tt31841170", "1261763", "Don't Trouble the Trouble", "2026",
            "", 0, 0, "Malayalam", "Telugu", 156);
        MediaIdentity troubleNoRuntime = new MediaIdentity("movie", "tt31841170", "1261763", "Don't Trouble the Trouble", "2026",
            "", 0, 0, "Malayalam", "Telugu");
        assert trouble.withOriginalLanguage("Telugu").runtimeMinutes == 156 && trouble.withIds("tt1", "2").runtimeMinutes == 156;

        // Real case (2026-12-19): PlavioHD listed a 4K "Don't Say Good Luck (2026)" encode with a Telugu dub track under this title.
        byte[] wrong = buildMkvWithInfo("Don't Say Good Luck (2026)", 95.25 * 60_000);
        StreamSniffer.ContainerInfo wrongInfo = StreamSniffer.parseMatroskaInfo(wrong, wrong.length);
        assert wrongInfo.durationSec == 5715 && wrongInfo.title.equals("Don't Say Good Luck (2026)") : "MKV Info must give duration and title";
        assert StreamSniffer.parseMatroskaTracks(wrong, wrong.length).audioLanguages.equals(Arrays.asList("Telugu"));
        assert trouble.wrongFilmReason(wrongInfo.title, wrongInfo.durationSec) != null : "95-min film titled differently is not a 156-min film";
        assert troubleNoRuntime.wrongFilmReason(wrongInfo.title, wrongInfo.durationSec) != null : "Mismatched title alone rejects when runtime is unknown";
        assert trouble.wrongFilmReason("", 5715) != null : "Untitled copies of the wrong film fail the runtime check";
        assert troubleNoRuntime.wrongFilmReason("", 5715) == null : "No title and no runtime: cannot judge";

        // Right film: site-banner tags, scene names and OTT cuts all pass.
        assert trouble.wrongFilmReason("(Movies4u.Foo)", 8917) == null;
        assert trouble.wrongFilmReason("Visit & Support -::- Vegamovies -::-", 8917) == null;
        assert trouble.wrongFilmReason("Dont.Trouble.the.Trouble.2026.1080p.NF.WEB-DL", 8917) == null;
        assert trouble.wrongFilmReason("Don't Trouble the Trouble (2026)", 8917) == null;
        assert trouble.wrongFilmReason("", 0) == null && trouble.wrongFilmReason(null, 0) == null;
        // An embedded title naming this film beats a wrong catalog runtime.
        assert trouble.wrongFilmReason("Don't Trouble the Trouble (2026)", 5715) == null;
        // A dub-market title with the right running time is kept.
        MediaIdentity hiNanna = new MediaIdentity("movie", "tt26733317", "", "Hi Nanna", "2023", "", 0, 0, "Telugu", "Telugu", 155);
        assert hiNanna.wrongFilmReason("Hi Papa (2023)", 155 * 60) == null;
        assert hiNanna.wrongFilmReason("Hi Papa (2019)", 155 * 60) != null : "Different title and year is a different film";
        MediaIdentity rrr = new MediaIdentity("movie", "tt8178634", "579974", "RRR", "2022", "", 0, 0, "Telugu", "Telugu", 187);
        assert rrr.wrongFilmReason("RRR (Rise Roar Revolt) (2022)", 182 * 60) == null;
        MediaIdentity blade = new MediaIdentity("movie", "tt1856101", "335984", "Blade Runner 2049", "2017", "", 0, 0, "English", "Original", 164);
        assert blade.wrongFilmReason("Blade.Runner.2049.2017.2160p", 0) == null;
        assert rrr.wrongFilmReason("", 170 * 60) == null && rrr.wrongFilmReason("", 240 * 60) == null : "OTT and extended cuts stay in band";
        assert rrr.wrongFilmReason("", 60) != null : "A one-minute sample is not the film";
        // Series episodes are never judged by the movie rules.
        MediaIdentity ep = new MediaIdentity("series", "tt0903747", "1396", "Breaking Bad", "2008", "", 1, 1, "English", "Original", 49);
        assert ep.wrongFilmReason("Something Else (1999)", 60) == null;

        // MP4 running time from moov/mvhd.
        byte[] mvhd = new byte[108];
        putU32(mvhd, 0, 108); putFourCc(mvhd, 4, "mvhd");
        putU32(mvhd, 20, 1000); putU32(mvhd, 24, 8_917_000);
        byte[] mp4 = concat(new byte[] { 0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0 }, wrapBox("moov", mvhd));
        assert StreamSniffer.parseMp4Info(mp4, mp4.length).durationSec == 8917;
        byte[] noMvhd = buildSynthetic4kMp4("tel", 3840, 2160);
        assert StreamSniffer.parseMp4Info(noMvhd, noMvhd.length).durationSec == 0;

        // End to end through the prober: the wrong film is dropped, the right one passes.
        byte[] right = buildMkvWithInfo("(Movies4u.Foo)", 148.6 * 60_000);
        com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        for (String[] route : new String[][] { { "/wrong.mkv", "w" }, { "/right.mkv", "r" } }) {
            final byte[] body = route[1].equals("w") ? wrong : right;
            srv.createContext(route[0], ex -> {
                ex.getResponseHeaders().set("Content-Type", "video/x-matroska");
                ex.getResponseHeaders().set("Content-Range", "bytes 0-" + (body.length - 1) + "/" + body.length);
                ex.sendResponseHeaders(206, body.length);
                try (java.io.OutputStream os = ex.getResponseBody()) { os.write(body); }
            });
        }
        srv.start();
        try {
            String base = "http://127.0.0.1:" + srv.getAddress().getPort();
            assert StreamSniffer.inspect(base + "/wrong.mkv", null, false, 3000, trouble) == null : "Prober must drop the wrong film";
            assert StreamSniffer.inspect(base + "/wrong.mkv", null, false, 3000, null) != null : "Without an identity the prober is unchanged";
            StreamSniffer.StreamInfo ok = StreamSniffer.inspect(base + "/right.mkv", null, false, 3000, trouble);
            assert ok != null && ok.audioLanguages.contains("Telugu") : "Prober must keep the right film";
            assert StreamSniffer.inspect(base + "/wrong.mkv", null, false, 3000, ep) != null : "Series identities are not judged";
        } finally {
            srv.stop(0);
        }
    }

    /**
     * Real case (2026-12-20): MovieBox/NuviBox MP4s put a ~10MB moov at the front. The Telugu
     * audio trak starts megabytes in, past the 64KB head read, so Telugu was never confirmed.
     */
    /**
     * Real case (2026-12-20): PixelDrain allows 9 open connections per IP and answers the 10th
     * with 403 max_concurrent_downloads. 14 workers plus a seek's lingering sockets broke 4K playback.
     */
    private static void verifyConnectionCap() throws Exception {
        assert ParallelRangeFetcher.hostWorkerCap("https://pixeldrain.dev/api/file/abc") == ParallelRangeFetcher.PIXELDRAIN_WORKERS
            && ParallelRangeFetcher.hostWorkerCap("https://cdn.pixeldrain.com/x") == ParallelRangeFetcher.PIXELDRAIN_WORKERS
            && ParallelRangeFetcher.hostWorkerCap("https://notpixeldrain.dev/x") == Integer.MAX_VALUE
            && ParallelRangeFetcher.PIXELDRAIN_WORKERS < 9;
        assert ParallelRangeFetcher.isConnectionRefusal(403, "https://pixeldrain.dev/api/file/abc")
            && !ParallelRangeFetcher.isConnectionRefusal(403, "https://archive.org/download/x.mkv")
            && ParallelRangeFetcher.isConnectionRefusal(429, "https://archive.org/download/x.mkv");

        // The household used its 6 GB: PixelDrain now serves 1 MiB/s, too slow for its 4K copy.
        assert StreamSniffer.parsePixeldrainCap("{\"server_overload\":false,\"speed_limit\":1048576,\"download_limit\":10000,"
            + "\"download_limit_used\":2223,\"transfer_limit\":6000000000,\"transfer_limit_used\":6515715087}") == 1048576L;
        assert StreamSniffer.parsePixeldrainCap("{\"speed_limit\":1048576,\"transfer_limit\":6000000000,"
            + "\"transfer_limit_used\":12345}") == 0L && StreamSniffer.parsePixeldrainCap("not json") == 0L;
        StreamSniffer.StreamInfo pd4k = new StreamSniffer.StreamInfo(
            "https://pixeldrain.dev/api/file/TiBTFxJY", null, 3840, 1636, 0, false,
            Arrays.asList("Telugu"), java.util.Collections.emptyList(),
            "PlavioHD", "", false, false, "plavio", "4K", 8_086_175_374L, true).withSeekable(true);
        StreamSniffer.StreamInfo pd1080 = new StreamSniffer.StreamInfo(
            "https://pixeldrain.dev/api/file/MoNRxpUE", null, 1920, 818, 0, false,
            Arrays.asList("Telugu"), java.util.Collections.emptyList(),
            "PlavioHD", "", false, false, "plavio", "1080p", 2_400_000_000L, true).withSeekable(true);
        try {
            StreamSniffer.setPixeldrainSpeedCap(0L);
            assert StreamSniffer.playbackQueue(Arrays.asList(pd1080, pd4k), "Telugu", "Telugu").get(0).url.equals(pd4k.url)
                : "Without a cap the 4K copy leads";
            StreamSniffer.setPixeldrainSpeedCap(1_048_576L);
            var capped = StreamSniffer.playbackQueue(Arrays.asList(pd4k, pd1080), "Telugu", "Telugu");
            assert capped.size() == 2 && capped.get(0).url.equals(pd1080.url) && capped.get(1).url.equals(pd4k.url)
                : "A capped PixelDrain 4K must fall behind a copy that can stream at the cap";
        } finally {
            StreamSniffer.setPixeldrainSpeedCap(0L);
        }

        byte[] body = new byte[3 * 1024 * 1024];
        for (int i = 0; i < body.length; i++) body[i] = (byte) (i * 31);
        java.util.concurrent.atomic.AtomicInteger refusals = new java.util.concurrent.atomic.AtomicInteger(2);
        com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/capped.mkv", ex -> {
            if (refusals.getAndDecrement() > 0) {
                ex.sendResponseHeaders(429, -1);
                ex.close();
                return;
            }
            String[] r = ex.getRequestHeaders().getFirst("Range").substring(6).split("-", 2);
            int from = Integer.parseInt(r[0]);
            int to = r.length > 1 && !r[1].isEmpty() ? Math.min(body.length - 1, Integer.parseInt(r[1])) : body.length - 1;
            ex.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + to + "/" + body.length);
            ex.sendResponseHeaders(206, to - from + 1);
            try (java.io.OutputStream os = ex.getResponseBody()) { os.write(body, from, to - from + 1); }
        });
        srv.start();
        try {
            ParallelRangeFetcher f = new ParallelRangeFetcher(
                "http://127.0.0.1:" + srv.getAddress().getPort() + "/capped.mkv", null, 1_000_000L, -1L, 4);
            assert f.open() == body.length - 1_000_000L : "A refused first connection must be retried, not fail the seek";
            byte[] got = new byte[4096];
            int n = 0;
            while (n < got.length) { int k = f.read(got, n, got.length - n); if (k < 0) break; n += k; }
            assert n == got.length && got[0] == body[1_000_000] && got[4095] == body[1_000_000 + 4095];
            f.close();
        } finally {
            srv.stop(0);
        }
    }

    private static void verifyLargeFrontMoov() throws Exception {
        byte[] tkhd = new byte[92];
        putU32(tkhd, 0, 92); putFourCc(tkhd, 4, "tkhd");
        putU32(tkhd, 84, 1920 << 16); putU32(tkhd, 88, 1080 << 16);
        byte[] vHdlr = new byte[32];
        putU32(vHdlr, 0, 32); putFourCc(vHdlr, 4, "hdlr"); putFourCc(vHdlr, 16, "vide");
        byte[] stbl = wrapBox("minf", wrapBox("stbl", wrapBox("stsz", new byte[300_000])));
        byte[] vTrak = wrapBox("trak", concat(tkhd, wrapBox("mdia", concat(vHdlr, stbl))));
        byte[] moov = wrapBox("moov", concat(concat(wrapBox("mvhd", new byte[100]), vTrak),
            concat(mp4AudioTrak("eng", "mp4a"), mp4AudioTrak("tel", "mp4a"))));
        byte[] file = concat(concat(new byte[] { 0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0 }, moov),
            wrapBox("mdat", new byte[400_000]));

        StreamSniffer.MkvMeta headOnly = StreamSniffer.parseMp4Meta(file, 65536);
        assert headOnly != null && headOnly.height == 1080 && headOnly.audioLanguages.isEmpty()
            : "Precondition: the audio traks lie past the 64KB head";

        com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        srv.createContext("/movie.mp4", ex -> {
            requests.incrementAndGet();
            String range = ex.getRequestHeaders().getFirst("Range");
            long from = 0, to = file.length - 1;
            if (range != null && range.startsWith("bytes=")) {
                String[] parts = range.substring(6).split("-", 2);
                from = Long.parseLong(parts[0]);
                if (parts.length > 1 && !parts[1].isEmpty()) to = Math.min(to, Long.parseLong(parts[1]));
            }
            int n = (int) (to - from + 1);
            ex.getResponseHeaders().set("Content-Type", "video/mp4");
            ex.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + to + "/" + file.length);
            ex.sendResponseHeaders(206, n);
            try (java.io.OutputStream os = ex.getResponseBody()) { os.write(file, (int) from, n); }
        });
        srv.start();
        try {
            String url = "http://127.0.0.1:" + srv.getAddress().getPort() + "/movie.mp4";
            byte[] compact = StreamSniffer.fetchMp4TrackHeaders(url, new java.util.HashMap<>(), file.length,
                file, 65536, 0L, 2000);
            StreamSniffer.MkvMeta whole = StreamSniffer.parseMp4Meta(compact, compact.length);
            assert whole != null && whole.width == 1920 && whole.height == 1080
                && whole.audioLanguages.equals(Arrays.asList("English", "Telugu"))
                : "Track headers past the head must be fetched: " + (whole == null ? null : whole.audioLanguages);
            assert StreamSniffer.fetchMp4TrackHeaders(url, new java.util.HashMap<>(), file.length,
                file, file.length, 0L, 2000) == null : "A moov already in the buffer needs no extra reads";

            requests.set(0);
            StreamSniffer.StreamInfo info = StreamSniffer.inspect(url, null, false, 4000);
            assert info != null && info.maxHeight == 1080 && info.hasAudioLanguage("Telugu")
                && info.audioEvidence("Telugu", "Telugu") == StreamSniffer.AudioEvidence.CONFIRMED
                : "inspect must confirm Telugu in a large front moov";
            assert requests.get() <= 8 : "Track header reads must stay few: " + requests.get();
        } finally {
            srv.stop(0);
        }
    }

    private static byte[] buildSynthetic4kMp4(String iso639_2, int width, int height) {
        // ftyp (16) + moov containing video trak (tkhd + mdia/hdlr=vide) and audio trak (mdia/mdhd + hdlr=soun)
        byte[] ftyp = new byte[] {
            0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0
        };
        byte[] tkhd = new byte[92];
        putU32(tkhd, 0, 92); putFourCc(tkhd, 4, "tkhd");
        putU32(tkhd, 84, width << 16); putU32(tkhd, 88, height << 16);
        byte[] vHdlr = new byte[32];
        putU32(vHdlr, 0, 32); putFourCc(vHdlr, 4, "hdlr"); putFourCc(vHdlr, 16, "vide");
        byte[] vMdia = wrapBox("mdia", vHdlr);
        byte[] vTrak = wrapBox("trak", concat(tkhd, vMdia));

        byte[] aMdhd = new byte[32];
        putU32(aMdhd, 0, 32); putFourCc(aMdhd, 4, "mdhd");
        int packed = ((iso639_2.charAt(0) - 0x60) << 10)
            | ((iso639_2.charAt(1) - 0x60) << 5)
            | (iso639_2.charAt(2) - 0x60);
        aMdhd[28] = (byte) ((packed >> 8) & 0xFF);
        aMdhd[29] = (byte) (packed & 0xFF);
        byte[] aHdlr = new byte[32];
        putU32(aHdlr, 0, 32); putFourCc(aHdlr, 4, "hdlr"); putFourCc(aHdlr, 16, "soun");
        byte[] aMdia = wrapBox("mdia", concat(aMdhd, aHdlr));
        byte[] aTrak = wrapBox("trak", aMdia);

        byte[] moov = wrapBox("moov", concat(vTrak, aTrak));
        return concat(ftyp, moov);
    }

    private static byte[] wrapBox(String type, byte[] payload) {
        byte[] out = new byte[8 + payload.length];
        putU32(out, 0, out.length);
        putFourCc(out, 4, type);
        System.arraycopy(payload, 0, out, 8, payload.length);
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static void putU32(byte[] buf, int off, int val) {
        buf[off] = (byte) ((val >>> 24) & 0xFF);
        buf[off + 1] = (byte) ((val >>> 16) & 0xFF);
        buf[off + 2] = (byte) ((val >>> 8) & 0xFF);
        buf[off + 3] = (byte) (val & 0xFF);
    }

    private static void putFourCc(byte[] buf, int off, String s) {
        for (int i = 0; i < 4; i++) buf[off + i] = (byte) s.charAt(i);
    }

    private static void verifyParallelRangeFetcher() throws Exception {
        final int totalLen = 3_400_000; // 3.4 MB spans 4 chunks (1 MB each + 0.4 MB tail)
        final byte[] payload = new byte[totalLen];
        for (int i = 0; i < totalLen; i++) payload[i] = (byte) ((i * 31 + (i >> 10) * 17) & 0xFF);
        final java.util.concurrent.atomic.AtomicInteger rangeHits = new java.util.concurrent.atomic.AtomicInteger(0);

        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var rangeWorkers = java.util.concurrent.Executors.newCachedThreadPool();
        server.setExecutor(rangeWorkers);
        var throttled = new java.util.concurrent.atomic.AtomicBoolean();
        server.createContext("/range.mkv", ex -> {
            String rh = ex.getRequestHeaders().getFirst("Range");
            long s = 0, e = totalLen - 1;
            if (rh != null && rh.startsWith("bytes=")) {
                rangeHits.incrementAndGet();
                String[] parts = rh.substring(6).split("-", 2);
                s = Long.parseLong(parts[0]);
                if (parts.length > 1 && !parts[1].isEmpty()) e = Math.min(totalLen - 1, Long.parseLong(parts[1]));
                if ("busy".equals(ex.getRequestURI().getQuery()) && s > 0 && throttled.compareAndSet(false, true)) {
                    ex.sendResponseHeaders(429, -1);
                    ex.close();
                    return;
                }
                int len = (int) (e - s + 1);
                ex.getResponseHeaders().set("Content-Range", "bytes " + s + "-" + e + "/" + totalLen);
                ex.sendResponseHeaders(206, len);
                try (java.io.OutputStream os = ex.getResponseBody()) {
                    os.write(payload, (int) s, len);
                }
            } else {
                ex.sendResponseHeaders(200, totalLen);
                try (java.io.OutputStream os = ex.getResponseBody()) {
                    os.write(payload);
                }
            }
        });
        server.createContext("/norange.mkv", ex -> {
            ex.sendResponseHeaders(200, totalLen);
            try (java.io.OutputStream os = ex.getResponseBody()) {
                os.write(payload);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            // 1. Full sequential multi-chunk HTTP 206 read
            ParallelRangeFetcher f1 = new ParallelRangeFetcher(
                "http://127.0.0.1:" + port + "/range.mkv", java.util.Collections.emptyMap(), 0L, -1L, 6);
            long openedLen = f1.open();
            assert openedLen == totalLen && !f1.isPassthrough() : "HTTP 206 server must activate parallel chunks";
            byte[] got = new byte[totalLen];
            int pos = 0;
            while (pos < totalLen) {
                int r = f1.read(got, pos, Math.min(65536, totalLen - pos));
                assert r > 0 : "Unexpected EOF at " + pos;
                pos += r;
            }
            assert f1.read(new byte[16], 0, 16) == -1 : "Must return -1 at exact EOF";
            f1.close();
            assert Arrays.equals(payload, got) : "ParallelRangeFetcher output must match source byte-for-byte";
            assert rangeHits.get() >= 4 : "Expected >=4 parallel chunk requests, got " + rangeHits.get();

            var busy = new ParallelRangeFetcher("http://127.0.0.1:" + port + "/range.mkv?busy",
                java.util.Collections.emptyMap(), 0L, -1L, 6);
            try {
                busy.open();
                byte[] recovered = new byte[totalLen];
                for (int offset = 0; offset < totalLen;) {
                    int n = busy.read(recovered, offset, totalLen - offset);
                    assert n > 0;
                    offset += n;
                }
                assert throttled.get() && busy.activeWorkerCount() <= 2 : "Back off after HTTP 429";
                assert Arrays.equals(payload, recovered) : "Throttling must not lose any bytes";
            } finally {
                busy.close();
            }

            // 2. Mid-file seek read
            int seekOff = 1_500_000;
            ParallelRangeFetcher f2 = new ParallelRangeFetcher(
                "http://127.0.0.1:" + port + "/range.mkv", java.util.Collections.emptyMap(), seekOff, -1L, 4);
            long rem = f2.open();
            assert rem == totalLen - seekOff && !f2.isPassthrough();
            byte[] tail = new byte[totalLen - seekOff];
            int tp = 0;
            while (tp < tail.length) {
                int r = f2.read(tail, tp, Math.min(32768, tail.length - tp));
                assert r > 0;
                tp += r;
            }
            f2.close();
            for (int i = 0; i < tail.length; i++) {
                assert tail[i] == payload[seekOff + i] : "Mid-file seek mismatch at offset " + (seekOff + i);
            }

            // 2b. Simulate MKV SeekHead -> EOF Cues -> 0ms Head-Cache resume at byte 32,768 across chunk boundaries
            int mkvResumeOff = 32_768;
            ParallelRangeFetcher fHead = new ParallelRangeFetcher(
                "http://127.0.0.1:" + port + "/range.mkv", java.util.Collections.emptyMap(), mkvResumeOff, -1L, 6);
            long remHead = fHead.open();
            assert remHead == totalLen - mkvResumeOff && !fHead.isPassthrough();
            byte[] afterHead = new byte[totalLen - mkvResumeOff];
            int hp = 0;
            while (hp < afterHead.length) {
                int r = fHead.read(afterHead, hp, Math.min(65536, afterHead.length - hp));
                assert r > 0;
                hp += r;
            }
            fHead.close();
            for (int i = 0; i < afterHead.length; i++) {
                assert afterHead[i] == payload[mkvResumeOff + i] : "Head-cache resume mismatch at offset " + (mkvResumeOff + i);
            }

            // 3. HTTP 200 non-range server bypasses cleanly without breaking playback
            ParallelRangeFetcher f3 = new ParallelRangeFetcher(
                "http://127.0.0.1:" + port + "/norange.mkv", java.util.Collections.emptyMap(), 0L, -1L, 4);
            long len3 = f3.open();
            assert len3 == totalLen && f3.isPassthrough() : "HTTP 200 server must cleanly stay single-stream";
            byte[] head3 = new byte[128_000];
            int p3 = 0;
            while (p3 < head3.length) {
                int r = f3.read(head3, p3, head3.length - p3);
                assert r > 0;
                p3 += r;
            }
            f3.close();
            for (int i = 0; i < head3.length; i++) assert head3[i] == payload[i];

            // 5. Proactive Matroska HEAD (0..768 KB) + TAIL (EOF-256 KB Cues) RAM pre-warming -> 0 extra HTTP requests!
            ParallelRangeFetcher.clearCaches();
            String warmUrl = "http://127.0.0.1:" + port + "/range.mkv?warm=1";
            int hitsBeforePrewarm = rangeHits.get();
            assert ParallelRangeFetcher.prewarmBlocking(warmUrl, java.util.Collections.emptyMap())
                : "prewarmBlocking must populate HEAD and TAIL caches";
            assert ParallelRangeFetcher.isHeadCached(warmUrl) && ParallelRangeFetcher.isTailCached(warmUrl)
                : "Both HEAD and TAIL caches must be populated";
            assert rangeHits.get() == hitsBeforePrewarm + 2 : "Prewarm must issue exactly 2 range requests (HEAD + TAIL)";

            // 5a. Byte-0 MKV SeekHead probe (32 KB) -> ZERO extra HTTP requests!
            int hitsAfterPrewarm = rangeHits.get();
            ParallelRangeFetcher fSeekHead = new ParallelRangeFetcher(warmUrl, java.util.Collections.emptyMap(), 0L, -1L, 6);
            assert fSeekHead.open() == totalLen;
            byte[] seekHead = new byte[32768];
            int shPos = 0;
            while (shPos < seekHead.length) {
                int r = fSeekHead.read(seekHead, shPos, seekHead.length - shPos);
                assert r > 0;
                shPos += r;
            }
            fSeekHead.close();
            for (int i = 0; i < seekHead.length; i++) assert seekHead[i] == payload[i] : "SeekHead byte mismatch at " + i;
            assert rangeHits.get() == hitsAfterPrewarm : "Byte-0 MKV SeekHead probe must hit HEAD_CACHE with 0 HTTP calls!";

            // 5b. EOF MKV Cues read (last 64 KB) -> ZERO extra HTTP requests (0ms TAIL_CACHE hit)!
            int cuesStart = totalLen - 65536;
            ParallelRangeFetcher fCues = new ParallelRangeFetcher(warmUrl, java.util.Collections.emptyMap(), cuesStart, -1L, 6);
            assert fCues.open() == 65536;
            byte[] cues = new byte[65536];
            int cPos = 0;
            while (cPos < cues.length) {
                int r = fCues.read(cues, cPos, cues.length - cPos);
                assert r > 0;
                cPos += r;
            }
            fCues.close();
            for (int i = 0; i < cues.length; i++) assert cues[i] == payload[cuesStart + i] : "TAIL_CACHE Cues byte mismatch at " + i;
            assert rangeHits.get() == hitsAfterPrewarm : "EOF MKV Cues read must hit TAIL_CACHE with 0 HTTP calls!";

            // 5c. Cluster #1 resume at 32 KB across HEAD_CACHE -> Chunk 1 boundary (1.2 MB) -> byte-exact!
            int resumeOff = 32768;
            int resumeLen = 1_200_000;
            ParallelRangeFetcher fResume = new ParallelRangeFetcher(warmUrl, java.util.Collections.emptyMap(), resumeOff, resumeLen, 6);
            assert fResume.open() == resumeLen;
            byte[] resumed = new byte[resumeLen];
            int rPos = 0;
            while (rPos < resumeLen) {
                int r = fResume.read(resumed, rPos, Math.min(65536, resumeLen - rPos));
                assert r > 0;
                rPos += r;
            }
            fResume.close();
            for (int i = 0; i < resumeLen; i++) assert resumed[i] == payload[resumeOff + i] : "Resume byte mismatch at " + i;

            // 6. Persistent per-host CDN speed serialization round-trip (skips loopback)
            ParallelRangeFetcher.loadHostSpeeds("fast.r2.example=146.5;slow.r2.example=2.8;127.0.0.1=999.0");
            assert Math.abs(ParallelRangeFetcher.knownHostConnMbps("https://fast.r2.example/video.mkv") - 146.5) < 0.2;
            assert Math.abs(ParallelRangeFetcher.knownHostConnMbps("https://slow.r2.example/video.mkv") - 2.8) < 0.2;
            String exported = ParallelRangeFetcher.exportHostSpeeds();
            assert exported.contains("fast.r2.example=146.5") && exported.contains("slow.r2.example=2.8")
                && !exported.contains("127.0.0.1") : "Bad exported host speeds: " + exported;
            ParallelRangeFetcher.clearCaches();
        } finally {
            server.stop(0);
            rangeWorkers.shutdownNow();
        }
    }

    private static RecommendationEngine.MediaItem mkItem(
            String imdb, String type, String name, String year, String released,
            double rating, String lang, String country, String[] genres, String[] dirs,
            String[] cast, String desc, int runtimeMin, double trakt, int sitelinks) {
        RecommendationEngine.MediaItem m = new RecommendationEngine.MediaItem();
        m.id = imdb;
        m.imdbId = imdb;
        m.type = type;
        m.name = name;
        m.releaseInfo = year;
        m.year = RecommendationEngine.extractYear(year, released);
        m.released = released;
        m.releasedEpochMs = RecommendationEngine.parseReleasedEpochMs(released);
        m.imdbRating = rating;
        m.lang = lang;
        m.country = country;
        m.genres = new java.util.ArrayList<>(Arrays.asList(genres));
        m.directors = new java.util.ArrayList<>(Arrays.asList(dirs));
        m.cast = new java.util.ArrayList<>(Arrays.asList(cast));
        m.description = desc;
        m.runtime = runtimeMin > 0 ? (runtimeMin + " min") : "";
        m.runtimeMin = runtimeMin;
        m.poster = "https://img.example/" + imdb + ".jpg";
        m.background = "https://img.example/" + imdb + "_bg.jpg";
        m.trakt = trakt;
        m.sitelinks = sitelinks;
        m.sourceTag = "test";
        return m;
    }

    private static void verifyRecommendationEngine() {
        long nowMs = RecommendationEngine.parseReleasedEpochMs("2026-12-14T12:00:00.000Z");

        // 1. Anti-slop gate rejects future unreleased, low-rated slop, unrated placeholders, and short non-doc clips
        RecommendationEngine.MediaItem futureSlop = mkItem(
            "tt9000001", "movie", "Avengers: Doomsday", "2026", "2026-12-20T00:00:00.000Z",
            0.0, "English", "United States", new String[]{"Action", "Sci-Fi"}, new String[]{"Russo"},
            new String[]{"Actor A"}, "Future unreleased blockbuster.", 150, 800, 30);
        RecommendationEngine.MediaItem lowRatedSlop = mkItem(
            "tt23790696", "movie", "The Raja Saab", "2026", "2026-01-09T00:00:00.000Z",
            3.1, "Telugu", "India", new String[]{"Action", "Comedy"}, new String[]{"Maruthi"},
            new String[]{"Prabhas"}, "Low rated slop.", 140, 64, 6);
        RecommendationEngine.MediaItem unratedPlaceholder = mkItem(
            "tt9000002", "movie", "The Mosquito Bowl", "2026", "",
            0.0, "English", "United States", new String[]{"Drama"}, new String[]{},
            new String[]{}, "No votes yet.", 110, 12, 0);
        RecommendationEngine.MediaItem shortPromo = mkItem(
            "tt9000003", "movie", "Random Behind The Scenes", "2025", "2025-05-01T00:00:00.000Z",
            7.5, "English", "United States", new String[]{"Drama"}, new String[]{"Dir"},
            new String[]{"Star"}, "Short promo clip.", 25, 100, 5);
        RecommendationEngine.MediaItem acclaimedNew = mkItem(
            "tt34365591", "movie", "Mahavatar Narsimha", "2025", "2025-08-01T00:00:00.000Z",
            8.5, "Telugu", "India", new String[]{"Action", "Drama"}, new String[]{"Ashwin Kumar"},
            new String[]{"Aditya Raj Sharma"}, "Mythological epic warrior battle for dharma.", 135, 120, 12);

        assert !RecommendationEngine.passesAntiSlop(futureSlop, nowMs, false) : "Future unreleased movie must be rejected";
        assert !RecommendationEngine.passesAntiSlop(lowRatedSlop, nowMs, false) : "3.1-rated slop must be rejected";
        assert !RecommendationEngine.passesAntiSlop(unratedPlaceholder, nowMs, false) : "Unrated placeholder must be rejected";
        assert !RecommendationEngine.passesAntiSlop(shortPromo, nowMs, false) : "25-min non-doc movie must be rejected";
        assert RecommendationEngine.passesAntiSlop(acclaimedNew, nowMs, false) : "Acclaimed released hit must pass";
        assert RecommendationEngine.passesAntiSlop(acclaimedNew, nowMs, true) : "Acclaimed 2025 hit must pass strict new release";

        // 2. Empirical-Bayes rating shrinkage tames tiny-vote 9.7 outliers below high-notoriety 8.5 classics
        RecommendationEngine.MediaItem tinyVoteOutlier = mkItem(
            "tt9000004", "movie", "Itllu Arjuna", "2026", "2026-03-01T00:00:00.000Z",
            9.7, "Telugu", "India", new String[]{"Action"}, new String[]{"Mahesh Uppala"},
            new String[]{"Newcomer"}, "Tiny sample rating.", 130, 3, 0);
        RecommendationEngine.MediaItem sitaRamam = mkItem(
            "tt20850406", "movie", "Sita Ramam", "2022", "2022-08-05T00:00:00.000Z",
            8.5, "Telugu", "India", new String[]{"Action", "Drama", "Romance"}, new String[]{"Hanu Raghavapudi"},
            new String[]{"Dulquer Salmaan", "Mrunal Thakur", "Rashmika Mandanna"},
            "An orphan soldier in Kashmir receives love letters from a mysterious woman across war borders.", 163, 260, 18);
        assert RecommendationEngine.bayesianQuality(sitaRamam) > RecommendationEngine.bayesianQuality(tinyVoteOutlier)
            : "Bayesian shrinkage must rank high-notoriety 8.5 above tiny-vote 9.7 outlier";

        // 3. Build rich pool for SGD Logistic Regression, People Graph, Language Preference, and MMR checks
        RecommendationEngine.MediaItem pushpa = mkItem(
            "tt9389998", "movie", "Pushpa: The Rise", "2021", "2021-12-17T00:00:00.000Z",
            7.6, "Telugu", "India", new String[]{"Action", "Crime", "Drama"}, new String[]{"Sukumar"},
            new String[]{"Allu Arjun", "Rashmika Mandanna", "Fahadh Faasil"},
            "A labourer rises through the smuggling syndicate of red sandalwood forests.", 179, 310, 22);
        RecommendationEngine.MediaItem rrr = mkItem(
            "tt8178634", "movie", "RRR", "2022", "2022-03-25T00:00:00.000Z",
            7.8, "Telugu", "India", new String[]{"Action", "Adventure", "Drama"}, new String[]{"S. S. Rajamouli"},
            new String[]{"N. T. Rama Rao Jr.", "Ram Charan", "Alia Bhatt"},
            "Two fearless revolutionaries fight colonial rule in an epic friendship.", 187, 500, 35);
        RecommendationEngine.MediaItem hiNanna = mkItem(
            "tt25433734", "movie", "Hi Nanna", "2023", "2023-12-07T00:00:00.000Z",
            8.2, "Telugu", "India", new String[]{"Drama", "Romance"}, new String[]{"Shouryuv"},
            new String[]{"Nani", "Mrunal Thakur"},
            "A devoted father tells his daughter the heartfelt love story of her mother.", 155, 180, 14);
        RecommendationEngine.MediaItem hanuNext = mkItem(
            "tt9000010", "movie", "Fauji", "2026", "2026-04-10T00:00:00.000Z",
            7.9, "Telugu", "India", new String[]{"Action", "Drama", "Romance"}, new String[]{"Hanu Raghavapudi"},
            new String[]{"Dulquer Salmaan", "Rashmika Mandanna"},
            "A fearless soldier writes letters during wartime romance across borders.", 162, 150, 10);
        RecommendationEngine.MediaItem genericTelugu = mkItem(
            "tt9000011", "movie", "Other Telugu Film", "2026", "2026-04-10T00:00:00.000Z",
            7.9, "Telugu", "India", new String[]{"Action", "Drama", "Romance"}, new String[]{"Unknown Director"},
            new String[]{"Unrelated Star A", "Unrelated Star B"},
            "A standard story set in a coastal town.", 162, 150, 10);
        RecommendationEngine.MediaItem dhurandhar = mkItem(
            "tt39139925", "movie", "Dhurandhar: The Revenge", "2026", "2026-03-19T00:00:00.000Z",
            8.2, "Hindi", "India", new String[]{"Action", "Crime", "Thriller"}, new String[]{"Aditya Dhar"},
            new String[]{"Ranveer Singh", "Akshaye Khanna"},
            "An undercover intelligence operative dismantles a terror syndicate.", 158, 190, 16);
        RecommendationEngine.MediaItem horrorA = mkItem(
            "tt9000020", "movie", "Haunted Basement", "2025", "2025-10-15T00:00:00.000Z",
            7.4, "English", "United States", new String[]{"Horror", "Mystery"}, new String[]{"Horror Dir"},
            new String[]{"Scream Actor"}, "A demonic ghost haunts a cursed farmhouse in the woods.", 94, 210, 12);
        RecommendationEngine.MediaItem horrorB = mkItem(
            "tt9000021", "movie", "Cursed Attic", "2025", "2025-10-20T00:00:00.000Z",
            7.5, "English", "United States", new String[]{"Horror", "Mystery"}, new String[]{"Horror Dir"},
            new String[]{"Scream Actor"}, "A cursed ghost terrorizes a family in a dark farmhouse.", 92, 220, 12);
        RecommendationEngine.MediaItem frenchComedy = mkItem(
            "tt9000022", "movie", "Parisian Pastry", "2024", "2024-05-12T00:00:00.000Z",
            7.3, "French", "France", new String[]{"Comedy"}, new String[]{"Chef Dir"},
            new String[]{"French Comic"}, "A clumsy baker competes in a hilarious croissant tournament.", 96, 170, 11);
        RecommendationEngine.MediaItem dune2 = mkItem(
            "tt15239678", "movie", "Dune: Part Two", "2024", "2024-03-01T00:00:00.000Z",
            8.4, "English", "United States", new String[]{"Sci-Fi", "Adventure", "Action"}, new String[]{"Denis Villeneuve"},
            new String[]{"Timothee Chalamet", "Zendaya"}, "Paul Atreides unites with the Fremen across desert wars.", 166, 600, 40);
        RecommendationEngine.MediaItem breakingBad = mkItem(
            "tt0903747", "series", "Breaking Bad", "2008", "2008-01-20T00:00:00.000Z",
            9.5, "English", "United States", new String[]{"Crime", "Drama", "Thriller"}, new String[]{"Vince Gilligan"},
            new String[]{"Bryan Cranston", "Aaron Paul"}, "A chemistry teacher builds a crime empire.", 49, 900, 60);
        RecommendationEngine.MediaItem onePiece = mkItem(
            "tt0388629", "series", "One Piece", "1999", "1999-10-20T00:00:00.000Z",
            9.0, "Japanese", "Japan", new String[]{"Animation", "Action", "Adventure"}, new String[]{"Konosuke Uda"},
            new String[]{"Mayumi Tanaka"}, "Pirate crew sails for the greatest treasure.", 24, 850, 55);

        java.util.List<RecommendationEngine.MediaItem> pool = Arrays.asList(
            futureSlop, lowRatedSlop, unratedPlaceholder, shortPromo, acclaimedNew, tinyVoteOutlier,
            sitaRamam, pushpa, rrr, hiNanna, hanuNext, genericTelugu, dhurandhar,
            horrorA, horrorB, frenchComedy, dune2, breakingBad, onePiece);

        // User completed Sita Ramam + watched 75% of Pushpa + saved RRR
        java.util.List<RecommendationEngine.UserSignal> signals = Arrays.asList(
            new RecommendationEngine.UserSignal("movie:tt20850406", "tt20850406", "", "movie",
                1.0, 1.25, nowMs - 86_400_000L, "complete", sitaRamam),
            new RecommendationEngine.UserSignal("movie:tt9389998", "tt9389998", "", "movie",
                0.78, 1.05, nowMs - 2 * 86_400_000L, "watch", pushpa),
            new RecommendationEngine.UserSignal("movie:tt8178634", "tt8178634", "", "movie",
                0.85, 1.0, nowMs - 3 * 86_400_000L, "save", rrr)
        );

        RecommendationEngine.HomeFeed feed = RecommendationEngine.buildHomeFeed(
            pool, signals, "Original", CatalogRecommender.ALL_LANGUAGES, nowMs);

        // Slop rejected count must include futureSlop, lowRatedSlop, unratedPlaceholder, shortPromo
        assert feed.filteredOutSlop >= 4 : "Expected >=4 slop items rejected, got " + feed.filteredOutSlop;
        // Model learned Telugu as #1 language and Action/Drama as top genres
        assert "Telugu".equals(feed.languageOrder.get(0)) : "Expected Telugu #1 language, got " + feed.languageOrder;
        assert feed.model.topGenres(3).contains("Action") && feed.model.topGenres(3).contains("Drama")
            : "Expected Action & Drama learned, got " + feed.model.topGenres(4);

        // Director + Cast graph check: Fauji (same director Hanu Raghavapudi & Dulquer/Rashmika) MUST beat identical genericTelugu!
        RecommendationEngine.ScoredItem scHanu = RecommendationEngine.scoreItem(hanuNext, feed.model, nowMs, false);
        RecommendationEngine.ScoredItem scGeneric = RecommendationEngine.scoreItem(genericTelugu, feed.model, nowMs, false);
        RecommendationEngine.ScoredItem scHorror = RecommendationEngine.scoreItem(horrorA, feed.model, nowMs, false);
        RecommendationEngine.ScoredItem scFrench = RecommendationEngine.scoreItem(frenchComedy, feed.model, nowMs, false);
        assert scHanu.totalScore > scGeneric.totalScore
            : "Director+cast match must outscore generic same-genre film: " + scHanu.totalScore + " vs " + scGeneric.totalScore;
        assert scHanu.modelProb > scHorror.modelProb + 0.15
            : "SGD Logistic Regression must predict much higher probability for Telugu Action-Drama than English Horror: "
                + scHanu.modelProb + " vs " + scHorror.modelProb;
        assert scGeneric.totalScore > scFrench.totalScore : "Telugu Action-Drama must beat unrelated French Comedy";

        // Verify Home rails exist & zero slop leaks into ANY rail
        boolean hasTopPicks = false, hasNewAcclaimed = false, hasBecauseWatched = false;
        for (RecommendationEngine.Rail r : feed.rails) {
            if ("top_picks".equals(r.id)) hasTopPicks = true;
            if ("new_acclaimed".equals(r.id)) {
                hasNewAcclaimed = true;
                for (RecommendationEngine.ScoredItem si : r.items) {
                    assert si.item.imdbRating >= RecommendationEngine.MIN_NEW_RELEASE_FLOOR
                        : "New & acclaimed leaked low rating: " + si.item.name;
                    assert si.item.releasedEpochMs <= nowMs : "New & acclaimed leaked future movie: " + si.item.name;
                }
            }
            if ("because_watched".equals(r.id)) {
                hasBecauseWatched = true;
                assert r.title.contains("Sita Ramam") : "Expected Because you watched Sita Ramam, got " + r.title;
            }
            for (RecommendationEngine.ScoredItem si : r.items) {
                assert !"tt9000001".equals(si.item.imdbId) : "Future slop leaked into rail " + r.id;
                assert !"tt23790696".equals(si.item.imdbId) : "Low-rated slop leaked into rail " + r.id;
                assert !"tt9000002".equals(si.item.imdbId) : "Unrated slop leaked into rail " + r.id;
            }
        }
        assert hasTopPicks && hasNewAcclaimed && hasBecauseWatched
            : "Expected top_picks, new_acclaimed, and because_watched rails";

        // 4. Online Negative Learning ("Not for me"): dismissing horrorA hides it AND lowers SGD probability for unseen horrorB!
        double horrorBProbBefore = RecommendationEngine.scoreItem(horrorB, feed.model, nowMs, false).modelProb;
        java.util.List<RecommendationEngine.UserSignal> withDismiss = new java.util.ArrayList<>(signals);
        withDismiss.add(new RecommendationEngine.UserSignal("movie:tt9000020", "tt9000020", "", "movie",
            -1.0, 1.35, nowMs, "dismiss", horrorA));
        RecommendationEngine.HomeFeed feedAfterDismiss = RecommendationEngine.buildHomeFeed(
            pool, withDismiss, "Original", CatalogRecommender.ALL_LANGUAGES, nowMs);
        double horrorBProbAfter = RecommendationEngine.scoreItem(horrorB, feedAfterDismiss.model, nowMs, false).modelProb;
        assert horrorBProbAfter < horrorBProbBefore
            : "Dismissing Horror A must lower SGD probability for unseen Horror B: "
                + horrorBProbAfter + " vs " + horrorBProbBefore;
        for (RecommendationEngine.Rail r : feedAfterDismiss.rails) {
            for (RecommendationEngine.ScoredItem si : r.items) {
                assert !"tt9000020".equals(si.item.imdbId) : "Dismissed movie must never reappear in any rail";
            }
        }

        // 5. Item-item similarity ("More like this") for Sita Ramam ranks Fauji/Hi Nanna above Horror
        java.util.List<RecommendationEngine.ScoredItem> sims = RecommendationEngine.similarTo(
            sitaRamam, pool, feed.model, nowMs, 5);
        assert !sims.isEmpty() && ("tt9000010".equals(sims.get(0).item.imdbId) || "tt25433734".equals(sims.get(0).item.imdbId))
            : "Top similar to Sita Ramam should be Fauji or Hi Nanna, got " + (sims.isEmpty() ? "empty" : sims.get(0).item.name);

        // 5b. Exploratory Similar Sections + Session Anti-Repetition:
        // Repeated visits / refresh waves with trail exclusion must surface fresh, non-overlapping discoveries!
        {
            java.util.List<RecommendationEngine.MediaItem> widePool = new java.util.ArrayList<>(pool);
            for (int k = 0; k < 24; k++) {
                String tid = String.format(java.util.Locale.US, "tt9100%03d", k);
                String[] gs = (k % 3 == 0) ? new String[]{"Action", "Drama", "Romance"}
                    : (k % 3 == 1) ? new String[]{"Action", "Thriller", "Crime"}
                    : new String[]{"Drama", "Romance", "Mystery"};
                widePool.add(mkItem(tid, "movie", "Discovery Film " + k, String.valueOf(2018 + (k % 8)),
                    (2018 + (k % 8)) + "-06-15T00:00:00.000Z", 7.1 + (k % 12) * 0.1,
                    (k % 2 == 0) ? "Telugu" : "Hindi", "India", gs,
                    new String[]{"Indie Director " + k}, new String[]{"Actor " + k},
                    "A fresh cinema discovery story " + k + " across borders and mystery.", 130, 40 + (k % 5) * 15, 5));
            }
            RecommendationEngine.HomeFeed wideFeed = RecommendationEngine.buildHomeFeed(
                widePool, signals, "Original", CatalogRecommender.ALL_LANGUAGES, nowMs);
            boolean hasHiddenGems = false;
            for (RecommendationEngine.Rail r : wideFeed.rails) {
                if ("hidden_gems".equals(r.id)) hasHiddenGems = true;
            }
            assert hasHiddenGems : "Rich pool must generate dedicated hidden_gems exploration rail";

            java.util.Set<String> trail = new java.util.HashSet<>();
            RecommendationEngine.SimilarSections w1 = RecommendationEngine.buildSimilarSections(
                sitaRamam, widePool, wideFeed.model, nowMs, 6, 6, trail, null, 1);
            assert w1.similar.size() == 6 && !w1.explore.isEmpty() && !w1.exploreTitle.isEmpty()
                : "Expected populated similar + explore sections";
            java.util.Set<String> w1SimIds = new java.util.HashSet<>();
            for (RecommendationEngine.ScoredItem si : w1.similar) {
                w1SimIds.add(si.item.imdbId);
                trail.add(si.item.imdbId);
            }
            for (RecommendationEngine.ScoredItem ei : w1.explore) {
                assert !w1SimIds.contains(ei.item.imdbId) : "Explore section must not overlap similar section";
                trail.add(ei.item.imdbId);
            }
            RecommendationEngine.SimilarSections w2 = RecommendationEngine.buildSimilarSections(
                sitaRamam, widePool, wideFeed.model, nowMs, 6, 6, trail, null, 8);
            assert w2.similar.size() == 6 : "Second wave must still return 6 similar movies";
            int overlap = 0;
            for (RecommendationEngine.ScoredItem si : w2.similar) {
                if (w1SimIds.contains(si.item.imdbId)) overlap++;
            }
            assert overlap == 0 : "Fresh picks wave with exclusion trail must not repeat Wave 1 movies, overlap=" + overlap;
        }

        // 6. Real progress/event JSON round-trip parser + Wikidata release parser
        String progJson = "{\"movie:tt20850406\":{\"seconds\":8500,\"duration\":9600,\"completed\":true,\"updated\":" + nowMs
            + ",\"meta\":{\"id\":\"tt20850406\",\"imdb_id\":\"tt20850406\",\"type\":\"movie\",\"name\":\"Sita Ramam\",\"lang\":\"Telugu\"}}}";
        String evJson = "[{\"action\":\"dismiss\",\"type\":\"movie\",\"id\":\"tt9000020\",\"imdb\":\"tt9000020\",\"ts\":" + nowMs + "}]";
        java.util.List<RecommendationEngine.UserSignal> parsedSigs = RecommendationEngine.parseSignalsFromState(
            progJson, "[]", evJson, nowMs);
        assert parsedSigs.size() == 2 && parsedSigs.get(0).label == 1.0 && parsedSigs.get(1).label == -1.0;

        String wdJson = "{\"results\":{\"bindings\":[{\"imdb\":{\"value\":\"tt34365591\"},\"sitelinks\":{\"value\":\"12\"}}]}}";
        java.util.Map<String, Integer> wdParsed = CatalogRecommender.parseWikidataReleases(wdJson);
        assert wdParsed.getOrDefault("tt34365591", 0) == 12 : "Wikidata release parser failed";

        // 7. MiniJson.stringify round-trip on complete HomeFeed JSON
        String feedJson = MiniJson.stringify(feed.toJsonMap());
        java.util.Map<String, Object> roundTrip = MiniJson.asObject(MiniJson.parse(feedJson));
        assert roundTrip != null && MiniJson.asArray(roundTrip.get("rails")).size() == feed.rails.size();

        // 8. CatalogRecommender HomeFeed memoization + instant invalidation on language/state change
        try {
            java.io.File tmpDir = java.nio.file.Files.createTempDirectory("freedooom-rec-test").toFile();
            tmpDir.deleteOnExit();
            String miniCatalog = "[{\"id\":\"1\",\"imdb\":\"tt20850406\",\"title\":\"Sita Ramam\",\"year\":2022,"
                + "\"rating\":8.5,\"lang\":\"Telugu\",\"genres\":[\"Drama\",\"Romance\"],\"plot\":\"Classic love story.\"}]";
            CatalogRecommender rec = new CatalogRecommender(tmpDir, miniCatalog, CatalogRecommender.defaultStarterSeriesAndAnime());
            CatalogRecommender.FeedPayload p1 = rec.recommendWithJson("{}", "[]", "[]", "Original", false);
            assert !p1.cacheHit && p1.json != null && p1.json.contains("rails");
            CatalogRecommender.FeedPayload p2 = rec.recommendWithJson("{}", "[]", "[]", "Original", false);
            assert p2.cacheHit && p2.json.equals(p1.json) : "Unchanged inputs must return memoized HomeFeed JSON";
            CatalogRecommender.FeedPayload p3 = rec.recommendWithJson("{}", "[]", "[]", "Telugu", false);
            assert !p3.cacheHit : "Changing preferredLanguage must invalidate HomeFeed memoization";
        } catch (Exception e) {
            throw new AssertionError("CatalogRecommender memoization check failed", e);
        }

        // 8b. Search signals, "Because you searched" rail, bare-seed guard, in-pool language inference, and language/genre similarity boost
        {
            String searchEvJson = "[{\"action\":\"search\",\"type\":\"movie\",\"id\":\"tt9200001\",\"imdb\":\"tt9200001\",\"ts\":" + (nowMs - 5000L)
                + ",\"meta\":{\"id\":\"tt9200001\",\"imdb_id\":\"tt9200001\",\"type\":\"movie\",\"name\":\"Bare Search Title\"}}"
                + ",{\"action\":\"search\",\"type\":\"movie\",\"id\":\"tt8178634\",\"imdb\":\"tt8178634\",\"ts\":" + (nowMs - 60000L)
                + ",\"meta\":{\"id\":\"tt8178634\",\"imdb_id\":\"tt8178634\",\"type\":\"movie\",\"name\":\"RRR\",\"lang\":\"Telugu\",\"genre\":\"Action,Drama\"}}]";
            java.util.List<RecommendationEngine.UserSignal> parsedSearch = RecommendationEngine.parseSignalsFromState(
                "{}", "[]", searchEvJson, nowMs);
            assert parsedSearch.size() == 2 && "search".equals(parsedSearch.get(0).source) && Math.abs(parsedSearch.get(0).label - 0.42) < 0.001
                : "Search event must parse with source=search and label=0.42";

            java.util.List<RecommendationEngine.MediaItem> regPool = new java.util.ArrayList<>(pool);
            // Cinemeta-style Indian movie missing language, with director & cast overlapping Telugu pool
            RecommendationEngine.MediaItem baahubaliNoLang = mkItem(
                "tt2631186", "movie", "Baahubali: The Beginning", "2015", "2015-07-10T00:00:00.000Z",
                8.0, "", "India", new String[]{"Action", "Drama"},
                new String[]{"S. S. Rajamouli"}, new String[]{"Prabhas", "Rana Daggubati"},
                "An epic Indian kingdom battle for the throne.", 159, 600, 10);
            RecommendationEngine.MediaItem prabhasTelugu = mkItem(
                "tt9200010", "movie", "Salaar", "2023", "2023-12-22T00:00:00.000Z",
                7.2, "Telugu", "India", new String[]{"Action", "Drama"},
                new String[]{"Prashanth Neel"}, new String[]{"Prabhas", "Prithviraj Sukumaran"},
                "A fierce warrior defends his friend in a dystopian city.", 175, 420, 8);
            RecommendationEngine.MediaItem teluguAction2 = mkItem(
                "tt9200011", "movie", "Kalki 2898 AD", "2024", "2024-06-27T00:00:00.000Z",
                7.4, "Telugu", "India", new String[]{"Action", "Sci-Fi", "Drama"},
                new String[]{"Nag Ashwin"}, new String[]{"Prabhas", "Amitabh Bachchan"},
                "Mythology meets sci-fi bounty hunters in a futuristic world.", 180, 500, 9);
            RecommendationEngine.MediaItem teluguAction3 = mkItem(
                "tt9200012", "movie", "Eega", "2012", "2012-07-06T00:00:00.000Z",
                7.7, "Telugu", "India", new String[]{"Action", "Drama", "Fantasy"},
                new String[]{"S. S. Rajamouli"}, new String[]{"Nani", "Samantha"},
                "A murdered man reincarnates as a housefly to avenge his death.", 145, 380, 8);
            RecommendationEngine.MediaItem teluguAction4 = mkItem(
                "tt9200013", "movie", "Magadheera", "2009", "2009-07-31T00:00:00.000Z",
                7.7, "Telugu", "India", new String[]{"Action", "Drama", "Romance"},
                new String[]{"S. S. Rajamouli"}, new String[]{"Ram Charan", "Kajal Aggarwal"},
                "Reincarnated lovers confront an ancient rival across centuries.", 147, 410, 8);
            RecommendationEngine.MediaItem englishAction = mkItem(
                "tt9200014", "movie", "Generic Hollywood Action", "2024", "2024-05-01T00:00:00.000Z",
                7.5, "English", "United States", new String[]{"Action", "Drama"},
                new String[]{"John Smith"}, new String[]{"Chris Doe"},
                "Soldiers fight a covert war across borders.", 125, 450, 9);
            RecommendationEngine.MediaItem teluguMismatchGenre = mkItem(
                "tt9200015", "movie", "Telugu Pure Comedy", "2024", "2024-04-01T00:00:00.000Z",
                7.5, "Telugu", "India", new String[]{"Comedy"},
                new String[]{"Other Dir"}, new String[]{"Other Actor"},
                "Lighthearted family slapstick wedding comedy.", 128, 320, 6);
            regPool.add(baahubaliNoLang);
            regPool.add(prabhasTelugu);
            regPool.add(teluguAction2);
            regPool.add(teluguAction3);
            regPool.add(teluguAction4);
            regPool.add(englishAction);
            regPool.add(teluguMismatchGenre);

            RecommendationEngine.PoolIndex regIdx = RecommendationEngine.indexPool(regPool, nowMs);
            assert "Telugu".equals(baahubaliNoLang.effectiveLang())
                : "Expected in-pool director/cast inference to assign Telugu to Baahubali, got '" + baahubaliNoLang.effectiveLang() + "'";

            // Search for Baahubali (plus a newer bare-metadata search that must be skipped) -> Because you searched Baahubali rail!
            java.util.List<RecommendationEngine.UserSignal> searchSignals = new java.util.ArrayList<>(signals);
            RecommendationEngine.MediaItem bareSeed = new RecommendationEngine.MediaItem();
            bareSeed.id = "tt9299999"; bareSeed.imdbId = "tt9299999"; bareSeed.type = "movie"; bareSeed.name = "Bare Seed";
            searchSignals.add(new RecommendationEngine.UserSignal("movie:tt9299999", "tt9299999", "", "movie",
                0.42, 0.65, nowMs - 1000L, "search", bareSeed));
            searchSignals.add(new RecommendationEngine.UserSignal("movie:tt2631186", "tt2631186", "", "movie",
                0.42, 0.65, nowMs - 20000L, "search", baahubaliNoLang));
            RecommendationEngine.HomeFeed searchFeed = RecommendationEngine.buildHomeFeed(
                regPool, searchSignals, "Original", CatalogRecommender.ALL_LANGUAGES, nowMs);
            RecommendationEngine.Rail searchedRail = null;
            for (RecommendationEngine.Rail r : searchFeed.rails) {
                if ("because_searched".equals(r.id)) { searchedRail = r; break; }
            }
            assert searchedRail != null && searchedRail.title.contains("Baahubali")
                : "Expected Because you searched Baahubali rail (skipping bare seed), got " + (searchedRail != null ? searchedRail.title : "null");

            // Similarity for Baahubali must rank Telugu Action films ahead of English Action and unmatched-genre Telugu Comedy
            java.util.List<RecommendationEngine.ScoredItem> regSims = RecommendationEngine.similarTo(
                baahubaliNoLang, regIdx.cleanPool, searchFeed.model, nowMs, 10);
            int idxEega = -1, idxEng = -1, idxCom = -1;
            for (int i = 0; i < regSims.size(); i++) {
                String iid = regSims.get(i).item.imdbId;
                if ("tt9200012".equals(iid)) idxEega = i;
                if ("tt9200014".equals(iid)) idxEng = i;
                if ("tt9200015".equals(iid)) idxCom = i;
            }
            assert idxEega >= 0 && (idxEng < 0 || idxEega < idxEng)
                : "Same-language same-genre Telugu film must outrank English Action (eega=" + idxEega + ", eng=" + idxEng + ")";
            assert idxCom < 0 || idxEega < idxCom
                : "Matching-genre film must outrank unmatched-genre film (eega=" + idxEega + ", com=" + idxCom + ")";

            RecommendationEngine.SimilarSections regSections = RecommendationEngine.buildSimilarSections(
                baahubaliNoLang, regIdx.cleanPool, searchFeed.model, nowMs, 4, 4, null, null, 1);
            assert regSections.exploreTitle.contains("Telugu")
                : "Regional seed explore title should highlight language, got: " + regSections.exploreTitle;
        }

        // 8c. StreamBackend.httpGet 307/308 redirects, relative Location, cross-host credential stripping, scheme guard, hop limit
        try {
            com.sun.net.httpserver.HttpServer rSrv = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            int rPort = rSrv.getAddress().getPort();
            java.util.concurrent.atomic.AtomicReference<String> sameHostAuth = new java.util.concurrent.atomic.AtomicReference<>("");
            java.util.concurrent.atomic.AtomicReference<String> crossHostAuth = new java.util.concurrent.atomic.AtomicReference<>("UNSET");
            java.util.concurrent.atomic.AtomicReference<String> crossHostCookie = new java.util.concurrent.atomic.AtomicReference<>("UNSET");
            rSrv.createContext("/start", ex -> {
                ex.getResponseHeaders().set("Location", "/mid");
                ex.sendResponseHeaders(308, -1);
                ex.close();
            });
            rSrv.createContext("/mid", ex -> {
                ex.getResponseHeaders().set("Location", "http://127.0.0.1:" + rPort + "/final");
                ex.sendResponseHeaders(307, -1);
                ex.close();
            });
            rSrv.createContext("/final", ex -> {
                sameHostAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
                byte[] body = "{\"ok\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, body.length);
                try (java.io.OutputStream os = ex.getResponseBody()) { os.write(body); }
            });
            rSrv.createContext("/cross", ex -> {
                ex.getResponseHeaders().set("Location", "http://localhost:" + rPort + "/cross-target");
                ex.sendResponseHeaders(307, -1);
                ex.close();
            });
            rSrv.createContext("/cross-target", ex -> {
                crossHostAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
                crossHostCookie.set(ex.getRequestHeaders().getFirst("Cookie"));
                byte[] body = "cross-ok".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, body.length);
                try (java.io.OutputStream os = ex.getResponseBody()) { os.write(body); }
            });
            rSrv.createContext("/bad-scheme", ex -> {
                ex.getResponseHeaders().set("Location", "file:///etc/hosts");
                ex.sendResponseHeaders(302, -1);
                ex.close();
            });
            rSrv.createContext("/loop", ex -> {
                ex.getResponseHeaders().set("Location", "/loop");
                ex.sendResponseHeaders(307, -1);
                ex.close();
            });
            rSrv.start();
            try {
                String base = "http://127.0.0.1:" + rPort;
                java.util.Map<String, String> hdrs = new java.util.HashMap<>();
                hdrs.put("Authorization", "Bearer secret-token");
                hdrs.put("Cookie", "sid=abc");
                String ok = StreamBackend.httpGet(base + "/start", hdrs, 3000, 3000, 4096);
                assert "{\"ok\":true}".equals(ok) : "308->307 redirect chain failed: " + ok;
                assert "Bearer secret-token".equals(sameHostAuth.get()) : "Same-host redirect must preserve Authorization";

                String cross = StreamBackend.httpGet(base + "/cross", hdrs, 3000, 3000, 4096);
                assert "cross-ok".equals(cross) : "Cross-host 307 failed: " + cross;
                assert crossHostAuth.get() == null && crossHostCookie.get() == null
                    : "Cross-host redirect must strip Authorization and Cookie";

                boolean rejectedScheme = false;
                try { StreamBackend.httpGet(base + "/bad-scheme", null, 3000, 3000, 4096); }
                catch (java.io.IOException ioe) { rejectedScheme = true; }
                assert rejectedScheme : "Non-http/https redirect scheme must be rejected";

                boolean rejectedLoop = false;
                try { StreamBackend.httpGet(base + "/loop", null, 3000, 3000, 4096); }
                catch (java.io.IOException ioe) { rejectedLoop = true; }
                assert rejectedLoop : "Redirect loop must fail after max hops";
            } finally {
                rSrv.stop(0);
            }
        } catch (Exception e) {
            throw new AssertionError("StreamBackend redirect check failed", e);
        }

        // 9. Seekable 4K ranking, badge labeling, HTTP 206 vs 200 probe, and BackendResolver waiting for seekable 4K
        {
            var seekable4K = new StreamSniffer.StreamInfo(
                "https://cdn.r2.cloudflarestorage.com/movie_4k.mkv", null, 3840, 2160, 0L, false,
                java.util.List.of("Telugu"), java.util.Collections.emptyList(),
                "HdHub", "", false, false, "hdhub-stremio", "4K", 18_000_000_000L, true, true);
            var unseekable4K = new StreamSniffer.StreamInfo(
                "https://video-downloads.googleusercontent.com/abc", null, 3840, 2160, 0L, false,
                java.util.List.of("Telugu"), java.util.Collections.emptyList(),
                "PlavioHD", "", false, false, "plavio-stremio", "4K", 18_000_000_000L, true, false);
            var seekable1080 = new StreamSniffer.StreamInfo(
                "https://gothamnet.vip/master.m3u8", null, 1920, 1080, 4_000_000L, true,
                java.util.List.of("Telugu"), java.util.Collections.emptyList(),
                "VegaPlay", "", true, false, "vegaplay-direct", "1080p", 0L, true, true);
            var unseekable1080 = new StreamSniffer.StreamInfo(
                "https://video-downloads.googleusercontent.com/90s_s1e1_1080p.mkv", null, 1920, 1080, 0L, false,
                java.util.List.of("Hindi", "Telugu"), java.util.List.of("English"),
                "PlavioHD", "", false, false, "plavio-stremio", "1080p", 926_000_000L, true, false);
            var seekable720 = new StreamSniffer.StreamInfo(
                "https://img1.hscow.com/hls_mps/720/index.m3u8", null, 0, 720, 2_500_000L, true,
                java.util.List.of("Telugu"), java.util.Collections.emptyList(),
                "PlavioHD", "", true, false, "plavio-stremio", "720p", 0L, false, true);
            assert seekable4K.score("Telugu", "Telugu") > unseekable4K.score("Telugu", "Telugu")
                : "Seekable 4K must strictly beat unseekable 4K";
            assert unseekable4K.score("Telugu", "Telugu") < seekable1080.score("Telugu", "Telugu")
                : "Seekable 1080p must outrank non-seekable UHD";
            assert seekable1080.score("Telugu", "Telugu") > unseekable1080.score("Telugu", "Telugu")
                : "Seekable 1080p must strictly beat unseekable 1080p";
            assert unseekable1080.score("Telugu", "Telugu") < seekable720.score("Telugu", "Telugu")
                : "Seekable HD must outrank non-seekable 1080p";
            assert seekable4K.displayBadge("Telugu").endsWith(" · Seekable");
            assert seekable720.score("Original", "Telugu") > unseekable4K.score("Original", "Telugu");
            assert "Portuguese".equals(StreamSniffer.canonicalLanguage("por"));
            assert unseekable4K.displayBadge("Telugu").contains("No seek") : unseekable4K.displayBadge("Telugu");

            // BackendResolver must NOT settle early on a fast unseekable 4K when a second 4K provider returns seekable 4K
            StreamBackend.Spec specFastUnseek = new StreamBackend.Spec(
                "plavio-stremio", "PlavioHD", "stremio", "https://plavio.invalid", "",
                java.util.Set.of("movie"), java.util.Set.of("imdb"), 1, 1, true, true);
            StreamBackend.Spec specSlowSeek = new StreamBackend.Spec(
                "hdhub-stremio", "HdHub", "stremio", "https://hdhub.invalid", "",
                java.util.Set.of("movie"), java.util.Set.of("imdb"), 2, 1, true, true);
            StreamBackend.Provider fastUnseekProv = new StreamBackend.Provider() {
                @Override public StreamBackend.Spec spec() { return specFastUnseek; }
                @Override public StreamBackend.FetchResult resolve(MediaIdentity mid, ProviderHealth ph, java.util.concurrent.ExecutorService pool) {
                    return new StreamBackend.FetchResult("plavio-stremio", "PlavioHD",
                        java.util.List.of(unseekable4K), java.util.Collections.emptyList(), false, 10L);
                }
            };
            StreamBackend.Provider slowSeekProv = new StreamBackend.Provider() {
                @Override public StreamBackend.Spec spec() { return specSlowSeek; }
                @Override public StreamBackend.FetchResult resolve(MediaIdentity mid, ProviderHealth ph, java.util.concurrent.ExecutorService pool) {
                    try { Thread.sleep(160L); } catch (InterruptedException ignored) {}
                    return new StreamBackend.FetchResult("hdhub-stremio", "HdHub",
                        java.util.List.of(seekable4K), java.util.Collections.emptyList(), false, 160L);
                }
            };
            BackendResolver br = new BackendResolver(
                java.util.List.of(fastUnseekProv, slowSeekProv), new ProviderHealth(), null, 500L, 60L, 1200L, 2500L);
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            BackendResolver.Outcome[] outBox = new BackendResolver.Outcome[1];
            MediaIdentity mid = new MediaIdentity("movie", "tt12735488", "801688", "Kalki 2898 AD", "2024", "", 0, 0, "Telugu", "Telugu");
            br.start(mid, new BackendResolver.Listener() {
                @Override public void onProgress(BackendResolver.Progress p) {}
                @Override public void onComplete(BackendResolver.Outcome o) { outBox[0] = o; latch.countDown(); }
            });
            try {
                assert latch.await(3, java.util.concurrent.TimeUnit.SECONDS) : "BackendResolver timed out";
            } catch (InterruptedException ie) {
                throw new AssertionError(ie);
            }
            assert outBox[0] != null && !outBox[0].streams.isEmpty();
            assert outBox[0].streams.get(0).seekable && "hdhub-stremio".equals(outBox[0].streams.get(0).providerId)
                : "BackendResolver must wait for seekable 4K mirror instead of settling early on unseekable 4K";

            assert !StreamSniffer.isNoiseUrl("https://pixeldrain.dev/api/file/abc");
            assert !StreamSniffer.isNoiseUrl("https://pixeldrain.com/api/file/abc");
            assert StreamSniffer.isNoiseUrl("https://pixeldrain.dev/pixel.gif");
            assert StreamSniffer.isNoiseUrl("https://pixel.example.com/track");
            assert StreamSniffer.isNoiseUrl("https://pixeldrain.dev.example.com/api/file/abc");
            var refreshed = new java.util.concurrent.CountDownLatch(1);
            br.refresh(mid, java.util.List.of(seekable720, unseekable4K), java.util.List.of(), new BackendResolver.Listener() {
                public void onProgress(BackendResolver.Progress p) {}
                public void onComplete(BackendResolver.Outcome o) { outBox[0] = o; refreshed.countDown(); }
            });
            try {
                assert refreshed.await(3, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ie) {
                throw new AssertionError(ie);
            }
            assert outBox[0].streams.size() == 3 : "Refresh must merge and deduplicate existing mirrors";
            assert outBox[0].streams.get(0).url.equals(seekable4K.url);
            assert outBox[0].streams.get(1).url.equals(seekable720.url);

            // Live loopback HTTP 206 vs HTTP 200 probe inside StreamSniffer.inspect()
            try {
                com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", 0), 0);
                byte[] mkvStub = new byte[128];
                mkvStub[0] = 0x1A; mkvStub[1] = 0x45; mkvStub[2] = (byte) 0xDF; mkvStub[3] = (byte) 0xA3;
                srv.createContext("/seek206.mkv", ex -> {
                    ex.getResponseHeaders().set("Content-Type", "video/x-matroska");
                    boolean middle = "bytes=10000000000-10000000127".equals(ex.getRequestHeaders().getFirst("Range"));
                    ex.getResponseHeaders().set("Content-Range", middle
                        ? "bytes 10000000000-10000000127/20000000000" : "bytes 0-127/20000000000");
                    ex.sendResponseHeaders(206, mkvStub.length);
                    try (java.io.OutputStream os = ex.getResponseBody()) { os.write(mkvStub); }
                });
                srv.createContext("/headonly.mkv", ex -> {
                    if ("bytes=0-65535".equals(ex.getRequestHeaders().getFirst("Range"))) {
                        ex.getResponseHeaders().set("Content-Range", "bytes 0-127/20000000000");
                        ex.sendResponseHeaders(206, mkvStub.length);
                        try (var os = ex.getResponseBody()) { os.write(mkvStub); }
                    } else {
                        ex.sendResponseHeaders(403, -1);
                        ex.close();
                    }
                });
                srv.createContext("/noseek200.mkv", ex -> {
                    ex.getResponseHeaders().set("Content-Type", "video/x-matroska");
                    ex.sendResponseHeaders(200, mkvStub.length);
                    try (java.io.OutputStream os = ex.getResponseBody()) { os.write(mkvStub); }
                });
                srv.start();
                try {
                    int p = srv.getAddress().getPort();
                    var s206 = StreamSniffer.inspect("http://127.0.0.1:" + p + "/seek206.mkv", null, false, 2000);
                    var s200 = StreamSniffer.inspect("http://127.0.0.1:" + p + "/noseek200.mkv", null, false, 2000);
                    var headOnly = StreamSniffer.inspect("http://127.0.0.1:" + p + "/headonly.mkv", null, false, 2000);
                    assert headOnly != null && !headOnly.seekable : "A successful header cannot prove seeking works";
                    assert s206 != null && s206.seekable : "HTTP 206 direct MKV must be marked seekable=true";
                    assert s200 != null && !s200.seekable : "HTTP 200 direct MKV must be marked seekable=false";
                } finally {
                    srv.stop(0);
                }
            } catch (Exception e) {
                throw new AssertionError("HTTP 206/200 seekability inspect check failed", e);
            }

            // Series episode cache isolation: S1E1 cached outcome must NEVER be returned for S1E2
            StreamBackend.Provider epProv = new StreamBackend.Provider() {
                final StreamBackend.Spec sp = new StreamBackend.Spec(
                    "plavio-stremio", "PlavioHD", "stremio", "https://hd.plavio.site", "",
                    java.util.Set.of("series"), java.util.Set.of("imdb"), 1, 1, false, true);
                @Override public StreamBackend.Spec spec() { return sp; }
                @Override public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService pool) {
                    var info = new StreamSniffer.StreamInfo(
                        "https://img1.hscow.com/s" + id.season + "e" + id.episode + "/index.m3u8", null,
                        1280, 720, 0L, false, java.util.List.of("Telugu"), java.util.Collections.emptyList(),
                        "PlavioHD", "", true, false, "plavio-stremio", "S01E0" + id.episode, 0L, true, true);
                    return new StreamBackend.FetchResult("plavio-stremio", "PlavioHD",
                        java.util.List.of(info), java.util.Collections.emptyList(), false, 15L);
                }
            };
            BackendResolver epBr = new BackendResolver(
                java.util.List.of(epProv), new ProviderHealth(), null, 500L, 40L, 400L, 2000L);
            MediaIdentity ep1 = new MediaIdentity("series", "tt29764006", "242983", "90's - A Middle Class Biopic", "2024", "", 1, 1, "Telugu", "Telugu");
            MediaIdentity ep2 = new MediaIdentity("series", "tt29764006", "242983", "90's - A Middle Class Biopic", "2024", "", 1, 2, "Telugu", "Telugu");
            BackendResolver.Outcome[] epOut = new BackendResolver.Outcome[2];
            for (int i = 0; i < 2; i++) {
                final int idx = i;
                java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
                epBr.start(i == 0 ? ep1 : ep2, new BackendResolver.Listener() {
                    @Override public void onProgress(BackendResolver.Progress p) {}
                    @Override public void onComplete(BackendResolver.Outcome o) { epOut[idx] = o; l.countDown(); }
                });
                try {
                    assert l.await(3, java.util.concurrent.TimeUnit.SECONDS) : "Series resolve timed out";
                } catch (InterruptedException ie) {
                    throw new AssertionError(ie);
                }
            }
            assert epOut[0] != null && epOut[1] != null;
            assert epOut[0].streams.get(0).url.contains("s1e1") : "Expected S1E1 stream";
            assert epOut[1].streams.get(0).url.contains("s1e2") : "S1E2 must not reuse S1E1 cached stream";

            // Content-Disposition filename parsing & episode match filtering
            assert "(Movies4u.Foo).90's.S01E01.Episode 1.1080p.mkv".equals(
                StreamSniffer.extractDispositionFilename("attachment; filename=\"(Movies4u.Foo).90's.S01E01.Episode 1.1080p.mkv\""));
            assert StreamBackend.StremioProvider.episodeMatchStatus("(Movies4u.Foo).90's.S01E01.Episode 1.1080p.mkv", 1, 1) == 1;
            assert StreamBackend.StremioProvider.episodeMatchStatus("(Movies4u.Foo).90's.S01E03.Episode 3.1080p.mkv", 1, 1) == -1;
            assert StreamBackend.StremioProvider.episodeMatchStatus("90s.S01E01-E06.1080p.zip", 1, 1) == 0;
            assert StreamBackend.StremioProvider.episodeMatchStatus("480p · Hindi", 1, 1) == 0;

            // Live loopback Content-Disposition capture in inspect() and probeHead()
            try {
                com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", 0), 0);
                byte[] mkvStub = new byte[128];
                mkvStub[0] = 0x1A; mkvStub[1] = 0x45; mkvStub[2] = (byte) 0xDF; mkvStub[3] = (byte) 0xA3;
                srv.createContext("/ep1", ex -> {
                    ex.getResponseHeaders().set("Content-Type", "video/x-matroska");
                    ex.getResponseHeaders().set("Content-Disposition",
                        "attachment; filename=\"(Movies4u.Foo).90's.S01E01.Episode 1.1080p.mkv\"");
                    if ("HEAD".equalsIgnoreCase(ex.getRequestMethod())) {
                        ex.getResponseHeaders().set("Content-Length", "926676748");
                        ex.sendResponseHeaders(200, -1);
                    } else {
                        ex.sendResponseHeaders(200, mkvStub.length);
                        try (java.io.OutputStream os = ex.getResponseBody()) { os.write(mkvStub); }
                    }
                });
                srv.start();
                try {
                    int p = srv.getAddress().getPort();
                    var hi = StreamSniffer.probeHead("http://127.0.0.1:" + p + "/ep1", null, 2000);
                    assert hi != null && hi.status == 200 && hi.contentLength == 926676748L
                        && hi.fileName.contains("S01E01") && hi.fileName.contains("1080p")
                        : "probeHead must parse Content-Disposition and Content-Length";
                    var si = StreamSniffer.inspect("http://127.0.0.1:" + p + "/ep1", null, false, 2000);
                    assert si != null && si.releaseLabel.contains("S01E01")
                        : "inspect must capture Content-Disposition filename";
                } finally {
                    srv.stop(0);
                }
            } catch (Exception e) {
                throw new AssertionError("Content-Disposition loopback check failed", e);
            }

            // Regression checks: MiniJson truncation & integer overflow
            assert MiniJson.parse("{\"a\":1") == null : "Truncated object must not parse";
            assert MiniJson.parse("[1,2") == null : "Truncated array must not parse";
            assert MiniJson.parse("{\"a\":\"unterminated") == null : "Truncated string must not parse";
            assert MiniJson.parse("{\"a\":1} trailing") == null : "Trailing garbage must not parse";
            var bigNum = MiniJson.asObject(MiniJson.parse("{\"n\":99999999999999999999999}"));
            assert bigNum != null && MiniJson.numDouble(bigNum, "n", 0.0) > 1e20 : "Overflowing int must not become 0";

            // Regression checks: MediaIdentity accents, Roman numerals >= VII, sequel numbers, remake years
            var amelie = new MediaIdentity("movie", "tt0211915", "194", "Amélie", "2001", "122 min", 0, 0, "French", "French");
            assert amelie.wrongFilmReason("Amelie (2001)", 122 * 60) == null : "Accented title must match ASCII tag";
            var saw10 = new MediaIdentity("movie", "tt21807222", "951491", "Saw X", "2023", "118 min", 0, 0, "English", "English");
            assert saw10.wrongFilmReason("Saw 10 (2023)", 118 * 60) == null : "Roman numeral X must match 10";
            var dune2021 = new MediaIdentity("movie", "tt1160419", "438631", "Dune", "2021", "155 min", 0, 0, "English", "English");
            assert dune2021.wrongFilmReason("Dune (1984)", 137 * 60) != null : "Remake from 1984 must be rejected for 2021 film";
            assert dune2021.wrongFilmReason("Dune (2021)", 155 * 60) == null;
            var pushpa1 = new MediaIdentity("movie", "tt9389998", "690957", "Pushpa", "2021", "179 min", 0, 0, "Telugu", "Telugu");
            assert pushpa1.wrongFilmReason("Pushpa 2 (2024)", 200 * 60) != null : "Sequel number + year must be rejected";

            // Regression checks: StreamSniffer movie-title URLs, DTS Express MIME, Archive whole-word filename guard
            assert !StreamSniffer.isNoiseUrl("https://cdn.example.com/movies/Pixels.2015.1080p.mkv");
            assert !StreamSniffer.isNoiseUrl("https://cdn.example.com/movies/Thumbelina.1994.1080p.mp4");
            assert !StreamSniffer.isNoiseUrl("https://cdn.example.com/movies/The.Vast.of.Night.2019.1080p.mkv");
            assert !StreamSniffer.isNoiseUrl("https://cdn.example.com/shows/Trailer.Park.Boys.S01E01.1080p.mkv");
            assert StreamSniffer.isNoiseUrl("https://doubleclick.net/video.mp4");
            assert StreamSniffer.isNoiseUrl("https://cdn.example.com/trailers/movie.mp4");
            assert "audio/vnd.dts".equals(StreamSniffer.matroskaAudioMime("A_DTS/EXPRESS"));
            assert StreamBackend.ArchiveDirectProvider.isWrongMovieFilename("The.Batman.2022.1080p.mkv", "Iron Man");
            assert !StreamBackend.ArchiveDirectProvider.isWrongMovieFilename("LittleHearts2025.mp4", "Little Hearts");

            // Regression check: BackendResolver TIMEOUT counts toward provider failure streak instead of resetting it
            {
                ProviderHealth th = new ProviderHealth();
                StreamBackend.Spec tSpec = new StreamBackend.Spec(
                    "slow-t", "SlowT", "stremio", "https://slow.invalid", "",
                    java.util.Set.of("movie"), java.util.Set.of("imdb"), 0, 1, false, true);
                StreamBackend.Provider timeoutProv = new StreamBackend.Provider() {
                    @Override public StreamBackend.Spec spec() { return tSpec; }
                    @Override public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService p) {
                        return new StreamBackend.FetchResult("slow-t", "SlowT", java.util.List.of(), java.util.List.of(),
                            StreamBackend.FetchResult.Status.TIMEOUT, 100L);
                    }
                };
                BackendResolver tbr = new BackendResolver(java.util.List.of(timeoutProv), th, null, 200L, 50L, 400L, 1000L);
                MediaIdentity tid = new MediaIdentity("movie", "tt0133093", "603", "The Matrix", "1999", "", 0, 0, "English", "English");
                var tl = new java.util.concurrent.CountDownLatch(1);
                tbr.start(tid, new BackendResolver.Listener() {
                    @Override public void onProgress(BackendResolver.Progress p) {}
                    @Override public void onComplete(BackendResolver.Outcome o) { tl.countDown(); }
                });
                try { assert tl.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ie) { throw new AssertionError(ie); }
                assert th.consecutiveFailures("slow-t") == 1 : "TIMEOUT must increment failure streak, got " + th.consecutiveFailures("slow-t");
            }

            // Regression check: ParallelRangeFetcher retries a truncated chunk cleanly without skipping bytes
            try {
                int totalLen = 2 * 1024 * 1024;
                byte[] expected = new byte[totalLen];
                for (int i = 0; i < totalLen; i++) expected[i] = (byte) ((i * 31 + 7) & 0xFF);
                java.util.concurrent.atomic.AtomicInteger chunk1Hits = new java.util.concurrent.atomic.AtomicInteger(0);
                com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", 0), 0);
                srv.createContext("/trunc.bin", ex -> {
                    String range = ex.getRequestHeaders().getFirst("Range");
                    long start = 0, end = totalLen - 1;
                    if (range != null && range.startsWith("bytes=")) {
                        String[] parts = range.substring(6).split("-");
                        start = Long.parseLong(parts[0]);
                        if (parts.length > 1 && !parts[1].isEmpty()) end = Math.min(totalLen - 1, Long.parseLong(parts[1]));
                    }
                    int len = (int) (end - start + 1);
                    ex.getResponseHeaders().set("Content-Type", "application/octet-stream");
                    ex.getResponseHeaders().set("Accept-Ranges", "bytes");
                    ex.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + totalLen);
                    // On first hit of chunk 1 (start == 768KB), truncate body halfway and close socket!
                    if (start >= 768 * 1024 && start < 2 * 768 * 1024) {
                        if (chunk1Hits.getAndIncrement() == 0) {
                            ex.sendResponseHeaders(206, len);
                            try (java.io.OutputStream os = ex.getResponseBody()) {
                                os.write(expected, (int) start, len / 2);
                                os.flush();
                            }
                            return;
                        }
                    }
                    ex.sendResponseHeaders(206, len);
                    try (java.io.OutputStream os = ex.getResponseBody()) {
                        os.write(expected, (int) start, len);
                    }
                });
                srv.start();
                try {
                    String url = "http://127.0.0.1:" + srv.getAddress().getPort() + "/trunc.bin";
                    ParallelRangeFetcher fetcher = new ParallelRangeFetcher(url, java.util.Map.of(), 0L, -1L, 4);
                    long opened = fetcher.open();
                    assert opened == totalLen : "Expected " + totalLen + " got " + opened;
                    byte[] actual = new byte[totalLen];
                    int pos = 0;
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = fetcher.read(buf, 0, buf.length)) > 0) {
                        System.arraycopy(buf, 0, actual, pos, n);
                        pos += n;
                    }
                    fetcher.close();
                    assert pos == totalLen : "Truncated chunk skipped bytes: read " + pos + " of " + totalLen;
                    assert java.util.Arrays.equals(expected, actual) : "Truncated chunk corrupted stream bytes";
                    assert chunk1Hits.get() >= 2 : "Expected retry on truncated chunk 1";
                } finally {
                    srv.stop(0);
                }
            } catch (Exception e) {
                throw new AssertionError("ParallelRangeFetcher truncated-chunk retry check failed", e);
            }
        }

        // Fast-start 1080p + live background 4K notification during refresh before slow providers finish
        assert BackendResolver.UPGRADE_4K_WAIT_MS <= 1000L : "1080p must not wait 10s for 4K";
        assert BackendResolver.MAX_UPGRADE_WALL_MS <= 4000L : "Upgrade wall budget must stay fast";
        {
            MediaIdentity fastMovie = new MediaIdentity("movie", "tt8178634", "579974", "RRR", "2022", "", 0, 0, "Telugu", "Telugu", 187);
            StreamSniffer.StreamInfo hd1080 = new StreamSniffer.StreamInfo(
                "https://cdn.example/rrr-1080.mp4", null, 1920, 1080, 5000000, false,
                java.util.List.of("Telugu"), java.util.List.of(), "FastHD", "", false, false,
                "fast-hd", "1080p", 2_000_000_000L).withSeekable(true);
            StreamSniffer.StreamInfo uhd4k = new StreamSniffer.StreamInfo(
                "https://cdn.example/rrr-4k.mkv", null, 3840, 2160, 16000000, false,
                java.util.List.of("Telugu"), java.util.List.of(), "Slow4K", "", false, false,
                "slow-4k", "4K", 8_000_000_000L).withSeekable(true);
            StreamBackend.Spec hdSpec = new StreamBackend.Spec("fast-hd", "FastHD", "stremio", "https://a.invalid", "1080p",
                java.util.Set.of("movie"), java.util.Set.of("imdb"), 1, 1, false, true);
            StreamBackend.Spec uhdSpec = new StreamBackend.Spec("slow-4k", "Slow4K", "stremio", "https://b.invalid", "4K",
                java.util.Set.of("movie"), java.util.Set.of("imdb"), 2, 2, true, true);
            StreamBackend.Spec hangSpec = new StreamBackend.Spec("very-slow", "VerySlow", "stremio", "https://c.invalid", "4K",
                java.util.Set.of("movie"), java.util.Set.of("imdb"), 3, 2, true, true);
            StreamBackend.Provider fastHdProv = new StreamBackend.Provider() {
                public StreamBackend.Spec spec() { return hdSpec; }
                public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService pool) {
                    return new StreamBackend.FetchResult("fast-hd", "FastHD", java.util.List.of(hd1080), java.util.List.of(), false, 10L);
                }
            };
            StreamBackend.Provider slow4kProv = new StreamBackend.Provider() {
                public StreamBackend.Spec spec() { return uhdSpec; }
                public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService pool) {
                    try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                    return new StreamBackend.FetchResult("slow-4k", "Slow4K", java.util.List.of(uhd4k), java.util.List.of(), false, 150L);
                }
            };
            StreamBackend.Provider verySlowProv = new StreamBackend.Provider() {
                public StreamBackend.Spec spec() { return hangSpec; }
                public StreamBackend.FetchResult resolve(MediaIdentity id, ProviderHealth h, java.util.concurrent.ExecutorService pool) {
                    try { Thread.sleep(900); } catch (InterruptedException ignored) {}
                    return new StreamBackend.FetchResult("very-slow", "VerySlow", java.util.List.of(), java.util.List.of(), false, 900L);
                }
            };
            try {
                BackendResolver r = new BackendResolver(java.util.List.of(fastHdProv, slow4kProv, verySlowProv),
                    new ProviderHealth(), null, 50L, 20L, 60L, 2000L);
                java.util.concurrent.CountDownLatch live4k = new java.util.concurrent.CountDownLatch(1);
                java.util.concurrent.CountDownLatch doneAll = new java.util.concurrent.CountDownLatch(1);
                long[] liveAt = new long[1];
                long[] doneAt = new long[1];
                long t0 = System.currentTimeMillis();
                r.refresh(fastMovie, java.util.List.of(hd1080), java.util.List.of(), java.util.Set.of("fast-hd"),
                    new BackendResolver.Listener() {
                        public void onProgress(BackendResolver.Progress p) {
                            if (p != null && p.streams.stream().anyMatch(s -> s.isVerified4K() && s.seekable) && liveAt[0] == 0) {
                                liveAt[0] = System.currentTimeMillis() - t0;
                                live4k.countDown();
                            }
                        }
                        public void onComplete(BackendResolver.Outcome o) {
                            doneAt[0] = System.currentTimeMillis() - t0;
                            doneAll.countDown();
                        }
                    });
                assert live4k.await(1, java.util.concurrent.TimeUnit.SECONDS) : "Live 4K progress must fire during background refresh";
                assert doneAll.await(3, java.util.concurrent.TimeUnit.SECONDS);
                assert liveAt[0] < doneAt[0] - 200L : "4K notification must arrive before slowest provider completes (" + liveAt[0] + " vs " + doneAt[0] + ")";
                assert uhd4k.improvesPlayback(hd1080, "Telugu", "Telugu") : "Seekable 4K must qualify as upgrade over 1080p";
            } catch (Exception e) {
                throw new AssertionError("Background 4K progress check failed", e);
            }
        }
    }
}
