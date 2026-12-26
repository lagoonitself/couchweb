package com.freedooom.tv;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static com.freedooom.tv.StreamSniffer.*;

public class RankingChecks {
    private static final MediaIdentity MOVIE = new MediaIdentity("movie","tt1000001","42","Test","2026","",0,0,"Tamil","Telugu");

    static StreamInfo stream(String name, int height, boolean seek, String... audio) {
        return new StreamInfo("https://media.invalid/" + name, null, height * 16 / 9, height, 0, false,
            Arrays.asList(audio), List.of(), name, "", false, false, name, "", 0L, height > 0, seek);
    }

    static StreamBackend.Provider provider(String name, boolean uhd, int stage, long delay, AtomicReference<StreamInfo> result) {
        return new StreamBackend.Provider() {
            final StreamBackend.Spec spec = new StreamBackend.Spec(name,name,"stremio","https://test.invalid","",
                Set.of("movie"),Set.of("imdb"),1,stage,uhd,true);
            public StreamBackend.Spec spec() { return spec; }
            public StreamBackend.FetchResult resolve(MediaIdentity m, ProviderHealth h, ExecutorService pool) {
                try { Thread.sleep(delay); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return new StreamBackend.FetchResult(name,name,List.of(result.get()),List.of(),false,delay);
            }
        };
    }

    static BackendResolver.Outcome resolve(BackendResolver resolver) throws Exception {
        var result = new CompletableFuture<BackendResolver.Outcome>();
        resolver.start(MOVIE, new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { result.complete(o); }
        });
        return result.get(3, TimeUnit.SECONDS);
    }

    private static void checkTemporaryFailures() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var threads = Executors.newCachedThreadPool();
        server.setExecutor(threads);
        var requests = new ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicInteger>();
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            int count = requests.computeIfAbsent(path, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
            try {
                if (path.startsWith("/list")) {
                    if (count == 1 && !path.equals("/list-empty")) {
                        try { Thread.sleep(400); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    }
                    byte[] response = "{\"streams\":[]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, response.length);
                    exchange.getResponseBody().write(response);
                    return;
                }
                if (path.equals("/refused") || path.equals("/throttled") || path.equals("/unavailable")
                        || (path.equals("/temporary") && count == 1)) {
                    exchange.sendResponseHeaders(path.equals("/refused") ? 403 : path.equals("/throttled") ? 429 : 503, -1);
                    return;
                }
                if (path.equals("/slow") && count == 1) {
                    try { Thread.sleep(800); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                assert "bytes=100000-100127".equals(exchange.getRequestHeaders().getFirst("Range"));
                exchange.getResponseHeaders().set("Content-Range", path.equals("/wrong")
                    ? "bytes 0-127/200000" : "bytes 100000-100127/200000");
                int size = path.equals("/short") && count == 1 ? 24 : 128;
                exchange.sendResponseHeaders(206, size);
                exchange.getResponseBody().write(new byte[size]);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            for (String path : List.of("/temporary", "/short", "/slow")) {
                assert probeSeek(base + path, Map.of(), 200000, 1000) == SeekStatus.VERIFIED;
                assert requests.get(path).get() == 2;
            }
            for (String path : List.of("/refused", "/wrong")) {
                assert probeSeek(base + path, Map.of(), 200000, 1000) == SeekStatus.REJECTED;
                assert requests.get(path).get() == 1;
            }
            assert probeSeek(base + "/throttled", Map.of(), 200000, 1000) == SeekStatus.UNKNOWN;
            assert requests.get("/throttled").get() == 1;
            assert probeSeek(base + "/unavailable", Map.of(), 200000, 1000) == SeekStatus.UNKNOWN;
            assert requests.get("/unavailable").get() == 2;
            assert StreamBackend.StremioProvider.fetchListing(base + "/list", true, 150).contains("streams");
            assert requests.get("/list").get() == 2;
            assert StreamBackend.StremioProvider.fetchListing(base + "/list-empty", true, 150).contains("streams");
            assert requests.get("/list-empty").get() == 1;
            try {
                StreamBackend.StremioProvider.fetchListing(base + "/list-series", false, 150);
                throw new AssertionError("Episode listing retried");
            } catch (java.net.SocketTimeoutException expected) {
                assert requests.get("/list-series").get() == 1;
            }
            // A later, independently verified range can recover a wrongly demoted
            // movie. Hard failures stay below the seekable HD fallback.
            for (String path : List.of("/recovered", "/refused")) {
                var missed = new StreamInfo(base + path, Map.of(), 3840,1600,0,false,
                    List.of("Telugu"),List.of(),"UHD","",false,false,"recheck","",200000L,true,false);
                var hd = stream("fallback",1080,true,"Telugu");
                var resolver = new BackendResolver(List.of(
                    provider("uhd",true,1,0,new AtomicReference<>(missed)),
                    provider("hd",false,1,10,new AtomicReference<>(hd))),
                    new ProviderHealth(),null,100,20,1000,1800);
                var winner = resolve(resolver).streams.get(0);
                assert winner.seekable;
                assert winner.isVerified4K() == path.equals("/recovered");
                assert requests.get(path).get() == (path.equals("/recovered") ? 1 : 2);
            }
            var failedProviders = new ArrayList<StreamBackend.Provider>();
            for (var status : StreamBackend.FetchResult.Status.values()) {
                failedProviders.add(new StreamBackend.Provider() {
                    public StreamBackend.Spec spec() {
                        return new StreamBackend.Spec(status.name(),status.name(),"stremio","https://test.invalid","",
                            Set.of("movie"),Set.of("imdb"),1,1,false,true);
                    }
                    public StreamBackend.FetchResult resolve(MediaIdentity m, ProviderHealth h, ExecutorService pool) {
                        return new StreamBackend.FetchResult(status.name(),status.name(),List.of(),List.of(),status,1L);
                    }
                });
            }
            var empty = resolve(new BackendResolver(failedProviders,new ProviderHealth(),null,40,20,300,1500));
            assert empty.streams.isEmpty();
            assert empty.searchDetails.contains("1 timed out") && empty.searchDetails.contains("1 failed")
                && empty.searchDetails.contains("1 returned unverified links");
            var uhd = stream("uhd",2160,true,"Telugu");
            var pending = uhd.withSeekStatus(SeekStatus.UNKNOWN).withProvider("one","One","",200000)
                .withSite("One","").withHints("Telugu",2160);
            var backup = stream("backup",1080,true,"Telugu");
            assert !pending.seekable && !pending.idealFor("Telugu","Telugu");
            assert pending.displayBadge("Telugu").contains("Seek unverified");
            assert pending.sourceLabel("Telugu","Telugu").contains("Seek unverified");
            assert rankStreams(List.of(pending,backup),"Telugu","Telugu").streams.get(0) == backup;
            assert stream("unknown-quality",0,true,"Telugu").score("Telugu") > pending.score("Telugu");
            for (var pair : List.of(List.of(uhd,pending,backup),List.of(pending,uhd,backup))) {
                assert rankStreams(pair,"Telugu","Telugu").streams.get(0).idealFor("Telugu","Telugu");
            }
            assert !uhd.merge(uhd.withSeekable(false)).seekable;
            assert !pending.withSeekable(false).merge(uhd).seekable;
        } finally {
            server.stop(0);
            threads.shutdownNow();
        }
    }

    private static void checkPlaybackRequirements() {
        var hd = stream("hd",1080,true,"Telugu");
        var low = stream("low",720,true,"Telugu");
        var uhd = stream("uhd",2160,true,"Telugu");
        var wrong = stream("wrong",2160,true,"Hindi");
        var unknown = stream("unknown",2160,true).withHints("Telugu",2160);
        var rejected = List.of(low,wrong,uhd.withSeekable(false),hd.withSeekStatus(SeekStatus.UNKNOWN));
        assert playbackQueue(rejected,"Telugu","Tamil").isEmpty();
        assert !low.improvesPlayback(uhd.withSeekable(false),"Telugu","Tamil");
        assert playbackQueue(List.of(unknown,hd),"Telugu","Tamil").equals(List.of(hd,unknown));
        assert playbackQueue(List.of(hd,uhd),"Telugu","Tamil").equals(List.of(uhd,hd));
        assert playbackQueue(List.of(wrong,hd),"Original","Telugu").equals(List.of(hd));
        assert meetsVideoMinimum(1920,800) && meetsVideoMinimum(3840,1600);
        assert !meetsVideoMinimum(1280,720) && !meetsVideoMinimum(1280,960);
        assert !meetsVideoMinimum(0,0);
        assert meetsVideoMinimum(1912,800) && meetsVideoMinimum(1918,816);
        assert !meetsVideoMinimum(1920,720);
        assert !meetsVideoMinimum(1280,1024);
        assert "Hindi".equals(trackLanguage("hin","Telugu"));
        assert "Telugu".equals(trackLanguage("te-IN","Hindi"));
        assert trackLanguage("und","Hindi + Telugu") == null;
        assert trackLanguage("und","DTS-HD MA") == null;
        assert trackLanguage("fr","Telugu").equals("French");
        assert "Telugu".equals(trackLanguage("und","Telugu 5.1"));
        assert trackLanguage("zxx","Telugu")==null;
        assert audioPreference(6,640000,false) > audioPreference(2,192000,false);
        assert audioPreference(6,640000,false) > audioPreference(6,384000,false);
        assert audioPreference(2,128000,false) > audioPreference(6,640000,true);
        assert playbackFailure("Telugu","Telugu",1920,800,true)==null;
        assert playbackFailure("Telugu","Hindi",3840,2160,true)!=null;
        assert playbackFailure("Telugu",null,1920,1080,true)!=null;
        assert playbackFailure("Telugu","Telugu",1920,1080,false)!=null;
        assert playbackFailure("Telugu","Telugu",1280,720,true)!=null;
        assert selectedPlaybackFailure("Telugu","Hindi","Telugu",3840,2160,3840,2160,true)!=null;
        assert selectedPlaybackFailure("Telugu","Telugu","Hindi",3840,2160,3840,2160,true)!=null;
        assert selectedPlaybackFailure("Telugu","Telugu","Telugu",3840,2160,1280,720,true)!=null;
        assert selectedPlaybackFailure("Telugu","Telugu","Telugu",3840,2160,1920,800,true)==null;
        assert uhd.improvesPlayback(stream("advertised",2160,true,"Telugu").withPlayback(1920,800,true),"Telugu","Tamil");
        var conflict = parsePlaylist("https://test.invalid/master.m3u8", Map.of(),
            "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,LANGUAGE=\"hi\",NAME=\"Telugu\"\n"
            + "#EXT-X-STREAM-INF:RESOLUTION=3840x1600\nv.m3u8\n");
        assert conflict.hasAudioLanguage("Hindi") && !conflict.hasAudioLanguage("Telugu");
        Random order = new Random(20261220);
        for (int i=0;i<500;i++) {
            var list = new ArrayList<>(rejected);
            list.add(hd);
            list.add(unknown);
            Collections.shuffle(list, order);
            assert playbackQueue(list,"Telugu","Tamil").get(0).url.equals(hd.url);
        }
        // Opt-in 720p fallback stays off by default, accepts 720p (incl. cinema scope) only when enabled,
        // and never ranks or settles 720p ahead of eligible 1080p/4K streams.
        try {
            StreamSniffer.setAllow720p(true);
            assert meetsVideoMinimum(1280,720) && meetsVideoMinimum(1280,536);
            assert !meetsVideoMinimum(854,480) && !meetsVideoMinimum(0,0);
            assert !meetsFullHdMinimum(1280,720);
            assert playbackQueue(List.of(low.withSeekable(false)),"Telugu","Tamil").isEmpty();
            assert playbackQueue(List.of(low),"Telugu","Tamil").equals(List.of(low));
            var hls1080 = parsePlaylist("https://test.invalid/1080.m3u8", Map.of(),
                "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,LANGUAGE=\"te\",NAME=\"Telugu\"\n"
                + "#EXT-X-STREAM-INF:RESOLUTION=1920x1080\nv.m3u8\n").withSeekable(true);
            assert playbackQueue(List.of(low,hls1080),"Telugu","Tamil").get(0).url.equals(hls1080.url);
            assert hd.improvesPlayback(low,"Telugu","Tamil");
            assert playbackFailure("Telugu","Telugu",854,480,true).contains("720p");
            var only720 = new BackendResolver.Outcome(1L,MOVIE,List.of(low),List.of(),false,
                AudioEvidence.CONFIRMED,List.of("Telugu"),50L,false,"",Set.of("p1"));
            assert only720.needsExtendedSearch();
        } finally {
            StreamSniffer.setAllow720p(false);
        }
        assert !meetsVideoMinimum(1280,720);
        // A speed-capped PixelDrain 1080p stream must not suppress extended search for healthy mirrors.
        var cappedHd = parsePlaylist("https://pixeldrain.com/api/file/abc", Map.of(),
            "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,LANGUAGE=\"te\",NAME=\"Telugu\"\n"
            + "#EXT-X-STREAM-INF:RESOLUTION=1920x1080\nv.m3u8\n").withSeekable(true);
        cappedHd = new StreamInfo(cappedHd.url, cappedHd.headers, 1920, 1080, 0L, true,
            List.of("Telugu"), List.of(), "p1", "", false, false, "", "1080p", 10_000_000_000L)
            .withPlayback(1920, 1080, true);
        try {
            StreamSniffer.setPixeldrainSpeedCap(1_048_576L);
            var cappedOnly = new BackendResolver.Outcome(2L,MOVIE,List.of(cappedHd),List.of(),false,
                AudioEvidence.CONFIRMED,List.of("Telugu"),50L,false,"",Set.of("p1"));
            assert StreamSniffer.overHostSpeedCap(cappedHd) && cappedOnly.needsExtendedSearch();
        } finally {
            StreamSniffer.setPixeldrainSpeedCap(0L);
        }
    }

    public static void main(String[] args) throws Exception {
        checkTemporaryFailures();
        checkPlaybackRequirements();
        var hd = stream("hd",1080,false,"Telugu");
        var best = stream("best",2160,true,"Telugu","Tamil");
        var fast = new AtomicReference<>(hd);
        var late = new AtomicReference<>(best);
        var a = provider("fast",false,1,5,fast);
        var b = provider("archive-index",false,2,140,late);
        var health = new ProviderHealth();
        var resolver = new BackendResolver(List.of(a,b),health,null,40,20,300,1500);
        assert resolve(resolver).streams.get(0) == best : "No-seek HD settled before a misclassified provider returned seekable UHD";
        // A fast low-resolution result should not close discovery before a late HD source.
        var low = new AtomicReference<>(stream("low",720,true,"Telugu"));
        var lateHD = new AtomicReference<>(stream("late",1080,true,"Telugu"));
        var strict = new BackendResolver(List.of(provider("low",false,1,5,low),
            provider("late",false,2,180,lateHD)),new ProviderHealth(),null,40,20,60,1500);
        var found = resolve(strict);
        assert !found.needsExtendedSearch() && found.playbackQueue().equals(List.of(lateHD.get()));
        var extended = new CompletableFuture<BackendResolver.Outcome>();
        var all = new BackendResolver(List.of(provider("instant",true,1,5,late),
            provider("slower",false,2,650,lateHD)),new ProviderHealth(),null,10,20,60,1500);
        all.refresh(MOVIE,List.of(),List.of(),new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { extended.complete(o); }
        });
        assert extended.get(3,TimeUnit.SECONDS).playbackQueue().equals(List.of(best,lateHD.get()));
        var missing = new CompletableFuture<BackendResolver.Outcome>();
        all.refresh(MOVIE,List.of(stream("seed",1080,true,"Telugu")),List.of(),Set.of("instant"),new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { missing.complete(o); }
        });
        var filled = missing.get(3,TimeUnit.SECONDS);
        assert filled.completedProviders.equals(Set.of("instant","slower"));
        assert filled.playbackQueue().size()==2 && !filled.playbackQueue().contains(best);
        var single = new BackendResolver(List.of(a),health,null,40,20,300,1500);
        var unseekable = resolve(single);
        assert unseekable.streams.get(0) == hd;
        assert unseekable.needsExtendedSearch() && unseekable.playbackQueue().isEmpty();
        fast.set(best);
        assert resolve(single).streams.get(0) == best : "Low-quality cached playback suppressed a new search";

        var wrong = stream("wrong",2160,true,"Hindi");
        var hinted = stream("labeled",2160,true).withHints("Telugu",2160);
        assert hinted.audioEvidence("Telugu","Tamil") == AudioEvidence.UNVERIFIED : "Page text confirmed a track";
        assert !wrong.withHints("Telugu",2160).hasAudioLanguage("Telugu") : "Page text overruled the measured track list";
        var tracks = stream("labeled",1080,true,"Hindi");
        for (var merged : List.of(tracks.merge(hinted), hinted.merge(tracks))) {
            assert merged.audioEvidence("Telugu","Tamil") == AudioEvidence.MISMATCH;
        }
        var pool = new ArrayList<>(List.of(hd, best, wrong, hinted, stream("sd",480,true,"Telugu"),
            stream("hd-seek",1080,true,"Telugu"), stream("uhd-no",2160,false,"Telugu"),stream("unknown",2160,true)));
        Random random = new Random(9173);
        for (int i=0; i<500; i++) {
            Collections.shuffle(pool,random);
            var ranked = rankStreams(pool,"Telugu","Tamil");
            assert ranked.streams.get(0)==best;
            assert ranked.streams.get(1).siteName.equals("hd-seek");
            assert ranked.streams.indexOf(hd)<ranked.streams.indexOf(hinted);
            assert !ranked.languageFallback && ranked.topEvidence==AudioEvidence.CONFIRMED;
        }
        var earlier = stream("fallback",1080,true,"Telugu");
        assert best.improvesPlayback(hd,"Telugu","Tamil") && best.improvesPlayback(earlier,"Telugu","Tamil");
        assert earlier.improvesPlayback(hd,"Telugu","Tamil");
        assert !best.improvesPlayback(best,"Telugu","Tamil");
        assert !wrong.improvesPlayback(hd,"Telugu","Tamil");
        assert !hinted.improvesPlayback(hd,"Telugu","Tamil");
        assert !best.withSeekable(false).improvesPlayback(hd,"Telugu","Tamil");
        assert best.sourceLabel("Telugu","Tamil").contains("4K  ·  Seekable\nAudio  Telugu, Tamil");
        assert hd.sourceLabel("Telugu","Tamil").contains("No seek");
        assert hinted.sourceLabel("Telugu","Tamil").contains("unverified");

        // Re-probing the same URL can fix a transient 206 failure. Manual refresh
        // must not discard old working alternatives or keep a stale no-seek flag.
        var refresh = new CompletableFuture<BackendResolver.Outcome>();
        single.refresh(MOVIE, List.of(best.withSeekable(false), earlier), List.of(), new BackendResolver.Listener(){
            public void onProgress(BackendResolver.Progress p) {}
            public void onComplete(BackendResolver.Outcome o) { refresh.complete(o); }
        });
        var changed = refresh.get(2,TimeUnit.SECONDS);
        assert changed.streams.size() == 2 && changed.streams.get(0).idealFor("Telugu","Tamil");
        health.flagMislabeledAudio(MOVIE.canonicalTitleId(),best.url);
        fast.set(earlier);
        assert resolve(single).streams.get(0) == earlier : "A flagged result was reused";

        // No metadata, provider preference, arrival order or oversized file can
        // let a non-seekable mirror beat an equivalent audio match with seeking.
        int[] heights = {0,360,480,720,1080,1440,2160,4320};
        for (int h : heights) for (int other : heights) {
            var yes = stream("yes",h,true,"Telugu");
            var no = stream("no",other,false,"Telugu");
            assert rankStreams(List.of(no,yes),"Original","Telugu").streams.get(0) == yes;
            assert rankStreams(List.of(wrong,yes),"Telugu","Tamil").streams.get(0) == yes;
        }
        var tied = stream("z",2160,true,"Telugu");
        assert rankStreams(List.of(tied,best),"Telugu","Tamil").streams.get(0)==best;
        assert rankStreams(List.of(best,tied),"Telugu","Tamil").streams.get(0)==best;

        var raw = StreamBackend.parseStremioStreams("{\"streams\":["
            + "{\"name\":\"4K\",\"url\":\"https://one.invalid/a.mkv\"},"
            + "{\"name\":\"4K\",\"url\":\"https://one.invalid/b.mkv\"},"
            + "{\"name\":\"4K\",\"url\":\"https://two.invalid/c.mkv\"}]}", "Test");
        assert StreamBackend.StremioProvider.uhdMirrors(raw,2).equals(List.of(raw.get(0),raw.get(2)));

        var rawLow = new StreamBackend.RawStremioCandidate("https://media.invalid/low.mkv",
            Map.of(),"test","Telugu",720,List.of("Telugu"),0,List.of());
        var rawHD = new StreamBackend.RawStremioCandidate("https://media.invalid/hd.mkv",
            Map.of(),"test","1080p",1080,List.of(),0,List.of());
        var noRange = new StreamBackend.RawStremioCandidate("https://video-downloads.googleusercontent.com/bad",
            Map.of(),"test","multi",2160,List.of("Telugu"),0,List.of());
        var crowded = new ArrayList<>(Collections.nCopies(12, rawLow));
        crowded.add(noRange);
        crowded.add(rawHD);
        crowded.sort(StreamBackend.StremioProvider.probeOrder(MOVIE));
        assert crowded.get(0)==rawHD : "HD with unlisted audio was crowded out by Telugu 720p";
        assert StreamBackend.StremioProvider.uhdMirrors(crowded,5).isEmpty();

        String mpd = "<MPD xmlns='urn:mpeg:dash:schema:mpd:2011'><Period>"
            + "<AdaptationSet contentType='video'><Representation width='3840' height='1600' bandwidth='8000000'/></AdaptationSet>"
            + "<AdaptationSet mimeType='audio/mp4' lang='te'><Representation id='1'/></AdaptationSet>"
            + "<AdaptationSet contentType='text' lang='hi'><Representation id='2'/></AdaptationSet>"
            + "<AdaptationSet contentType='image'><Representation width='8192' height='4320'/></AdaptationSet>"
            + "</Period></MPD>";
        var dash = parseDash("https://test.invalid/video.mpd",Map.of(),new java.io.ByteArrayInputStream(mpd.getBytes()));
        assert dash.isVerified4K() && dash.maxWidth == 3840 && dash.maxHeight == 1600;
        assert dash.audioEvidence("Telugu","Tamil")==AudioEvidence.CONFIRMED && !dash.hasAudioLanguage("Hindi");
        assert dash.subtitleLanguages.equals(List.of("Hindi"));
        assert !dash.idealFor("Telugu","Tamil") && dash.sourceLabel("Telugu","Tamil").contains("Seek untested");
        assert rankStreams(List.of(dash,best),"Telugu","Tamil").streams.get(0)==best;
        assert playbackQueue(List.of(dash,earlier),"Telugu","Tamil").equals(List.of(earlier,dash));
        assert parseDash("https://test.invalid/m.mpd",Map.of(),
            new java.io.ByteArrayInputStream(("<!DOCTYPE MPD>"+mpd).getBytes()))==null;
        System.out.println("Source ranking, late providers, cache and audio evidence passed");
    }
}
