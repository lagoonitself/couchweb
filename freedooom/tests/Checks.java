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
        assert "Catflix · 4K · Tamil (ta)".equals(tagged.displayBadge("Original")) : tagged.displayBadge("Original");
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
        System.out.println("Playback timer, title matching, directory order, URL and stream sniffer checks passed");
    }
}
