package com.freedooom.tv;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Live multi-source candidate aggregator + persistent cache for RecommendationEngine.
 * Zero Android dependencies so it runs cleanly in both Android TV and plain JDK unit tests.
 */
final class CatalogRecommender {
    private static final String CINE = "https://v3-cinemeta.strem.io/";
    private static final String STREAMING_CAT = "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/";
    static String streamingCatalog(String source) throws IOException {
        String url;
        switch (source) {
            case "nfxprm": case "hstzee":
                url = "https://indiastreams.rdata.in/catalog/movie/" + source + ".json";
                break;
            case "jhs": case "nfx": case "amp":
                url = STREAMING_CAT + source + "/catalog/movie/" + source + ".json";
                break;
            default: throw new IOException("Unknown catalog");
        }
        return StreamBackend.httpGet(url, null, 2000, 4000, 1500000);
    }

    private static final long LIVE_CACHE_TTL_MS = 6L * 3600L * 1000L; // 6 hours
    private static final long META_CACHE_TTL_MS = 7L * 24L * 3600L * 1000L; // 7 days

    static final List<String> ALL_LANGUAGES = Collections.unmodifiableList(Arrays.asList(
        "Telugu", "Hindi", "Tamil", "Malayalam", "Kannada", "English",
        "Marathi", "Bengali", "Punjabi", "Korean", "Japanese", "Spanish", "French"
    ));

    private static final Map<String, String> WIKIDATA_LANG_QID = new LinkedHashMap<>();
    static {
        WIKIDATA_LANG_QID.put("Telugu", "Q8097");
        WIKIDATA_LANG_QID.put("Hindi", "Q1568");
        WIKIDATA_LANG_QID.put("Tamil", "Q5885");
        WIKIDATA_LANG_QID.put("Malayalam", "Q36236");
        WIKIDATA_LANG_QID.put("Kannada", "Q33673");
        WIKIDATA_LANG_QID.put("Marathi", "Q1571");
        WIKIDATA_LANG_QID.put("Bengali", "Q9610");
        WIKIDATA_LANG_QID.put("Punjabi", "Q58635");
        WIKIDATA_LANG_QID.put("Korean", "Q9176");
        WIKIDATA_LANG_QID.put("Japanese", "Q5287");
        WIKIDATA_LANG_QID.put("Spanish", "Q1321");
        WIKIDATA_LANG_QID.put("French", "Q150");
    }

    private static final ExecutorService FETCH_POOL = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "Freedooom-RecFetch");
        t.setDaemon(true);
        return t;
    });

    private final File cacheDir;
    private final List<RecommendationEngine.MediaItem> localCatalog;
    private final Map<String, RecommendationEngine.MediaItem> enrichedMetaCache = new ConcurrentHashMap<>();
    private final Object poolLock = new Object();
    private volatile List<RecommendationEngine.MediaItem> livePool = Collections.emptyList();
    private volatile long livePoolFetchedAtMs;
    private volatile int livePoolVersion;
    private volatile String livePoolLangKey = "";
    private volatile RecommendationEngine.HomeFeed lastFeed;
    private volatile String cachedFeedKey = "";
    private volatile RecommendationEngine.HomeFeed cachedFeed;
    private volatile String cachedFeedJson = "";
    private final Future<?> diskLoadFuture;

    CatalogRecommender(File cacheDir, String catalogJson, List<RecommendationEngine.MediaItem> extraStarters) {
        this.cacheDir = cacheDir;
        List<RecommendationEngine.MediaItem> base = new ArrayList<>();
        List<Object> arr = MiniJson.asArray(MiniJson.parse(catalogJson));
        if (arr != null) {
            for (Object o : arr) {
                RecommendationEngine.MediaItem m = RecommendationEngine.fromMap(
                    MiniJson.asObject(o), "movie", "local");
                if (m != null) base.add(m);
            }
        }
        if (extraStarters != null) {
            for (RecommendationEngine.MediaItem s : extraStarters) {
                if (s != null) {
                    s.curated = true;
                    if (s.sourceTag.isEmpty()) s.sourceTag = "local";
                    base.add(s);
                }
            }
        }
        this.localCatalog = Collections.unmodifiableList(base);
        // Load disk cache asynchronously so Activity.onCreate() never blocks on JSON file parsing
        this.diskLoadFuture = cacheDir != null ? FETCH_POOL.submit(this::loadDiskCache) : null;
    }

    private void awaitDiskCache() {
        Future<?> f = this.diskLoadFuture;
        if (f != null && !f.isDone()) {
            try { f.get(800, TimeUnit.MILLISECONDS); } catch (Exception ignored) {}
        }
    }

    static List<RecommendationEngine.MediaItem> defaultStarterSeriesAndAnime() {
        List<RecommendationEngine.MediaItem> out = new ArrayList<>();
        out.add(starter("tt0903747", "1396", "series", "Breaking Bad", "2008", "English", 9.5,
            Arrays.asList("Crime", "Drama", "Thriller"), Arrays.asList("Vince Gilligan"),
            Arrays.asList("Bryan Cranston", "Aaron Paul", "Anna Gunn"),
            "A chemistry teacher diagnosed with inoperable lung cancer turns to manufacturing and selling methamphetamine."));
        out.add(starter("tt12004706", "101352", "series", "Panchayat", "2020", "Hindi", 9.0,
            Arrays.asList("Comedy", "Drama"), Arrays.asList("Deepak Kumar Mishra"),
            Arrays.asList("Jitendra Kumar", "Raghubir Yadav", "Neena Gupta"),
            "An engineering graduate takes up a job as secretary of a panchayat office in a remote Indian village."));
        out.add(starter("tt7366338", "87108", "series", "Chernobyl", "2019", "English", 9.3,
            Arrays.asList("Drama", "History", "Thriller"), Arrays.asList("Johan Renck"),
            Arrays.asList("Jared Harris", "Stellan Skarsgard", "Emily Watson"),
            "In April 1986, an explosion at the Chernobyl nuclear power plant becomes one of the worst disasters in history."));
        out.add(starter("tt5753856", "70523", "series", "Dark", "2017", "German", 8.7,
            Arrays.asList("Mystery", "Sci-Fi", "Thriller"), Arrays.asList("Baran bo Odar"),
            Arrays.asList("Louis Hofmann", "Lisa Vicari", "Andreas Pietschmann"),
            "A family saga with a supernatural twist set in a German town where the disappearance of two young children exposes dark secrets."));
        out.add(starter("tt4574334", "66732", "series", "Stranger Things", "2016", "English", 8.7,
            Arrays.asList("Sci-Fi", "Horror", "Drama"), Arrays.asList("Matt Duffer", "Ross Duffer"),
            Arrays.asList("Millie Bobby Brown", "Finn Wolfhard", "Winona Ryder"),
            "When a young boy vanishes, a small town uncovers a mystery involving secret experiments and supernatural forces."));
        out.add(starter("tt11737520", "111110", "series", "One Piece (Live Action)", "2023", "English", 8.3,
            Arrays.asList("Action", "Adventure", "Fantasy"), Arrays.asList("Marc Jobst"),
            Arrays.asList("Inaki Godoy", "Emily Rudd", "Mackenyu"),
            "With his straw hat and ragtag crew, young pirate Monkey D. Luffy goes on an epic voyage for treasure."));
        out.add(starter("tt9544034", "93352", "series", "The Family Man", "2019", "Hindi", 8.7,
            Arrays.asList("Action", "Thriller", "Drama"), Arrays.asList("Raj Nidimoru", "Krishna D.K."),
            Arrays.asList("Manoj Bajpayee", "Priyamani", "Samantha Ruth Prabhu"),
            "A middle-class man secretly works as an intelligence officer for the Threat Analysis and Surveillance Cell."));
        out.add(starter("tt0944947", "1399", "series", "Game of Thrones", "2011", "English", 9.2,
            Arrays.asList("Action", "Adventure", "Fantasy"), Arrays.asList("David Benioff"),
            Arrays.asList("Emilia Clarke", "Peter Dinklage", "Kit Harington"),
            "Nine noble families fight for control over the lands of Westeros while an ancient enemy returns."));
        out.add(starter("tt0388629", "37854", "series", "One Piece", "1999", "Japanese", 9.0,
            Arrays.asList("Animation", "Action", "Adventure"), Arrays.asList("Konosuke Uda"),
            Arrays.asList("Mayumi Tanaka", "Kazuya Nakai", "Akemi Okamura"),
            "Monkey D. Luffy sets off on an adventure with his pirate crew in hopes of finding the greatest treasure ever, the One Piece."));
        out.add(starter("tt9335498", "85937", "series", "Demon Slayer: Kimetsu no Yaiba", "2019", "Japanese", 8.6,
            Arrays.asList("Animation", "Action", "Fantasy"), Arrays.asList("Haruo Sotozaki"),
            Arrays.asList("Natsuki Hanae", "Akari Kito", "Hiro Shimono"),
            "A boy joins the Demon Slayer Corps after his family is slaughtered and his younger sister is turned into a demon."));
        out.add(starter("tt2560140", "1429", "series", "Attack on Titan", "2013", "Japanese", 9.1,
            Arrays.asList("Animation", "Action", "Drama"), Arrays.asList("Tetsuro Araki"),
            Arrays.asList("Yuki Kaji", "Yui Ishikawa", "Marina Inoue"),
            "After his hometown is destroyed, young Eren Jaeger vows to cleanse the earth of the giant humanoid Titans."));
        out.add(starter("tt0877057", "13916", "series", "Death Note", "2006", "Japanese", 8.9,
            Arrays.asList("Animation", "Crime", "Mystery"), Arrays.asList("Tetsuro Araki"),
            Arrays.asList("Mamoru Miyano", "Kappei Yamaguchi"),
            "An intelligent high school student goes on a secret crusade to eliminate criminals using a supernatural notebook."));
        out.add(starter("tt1355642", "31911", "series", "Fullmetal Alchemist: Brotherhood", "2009", "Japanese", 9.1,
            Arrays.asList("Animation", "Action", "Adventure"), Arrays.asList("Yasuhiro Irie"),
            Arrays.asList("Romi Park", "Rie Kugimiya"),
            "Two brothers search for a Philosopher's Stone after an attempt to revive their deceased mother goes awry."));
        out.add(starter("tt12343534", "95479", "series", "Jujutsu Kaisen", "2020", "Japanese", 8.5,
            Arrays.asList("Animation", "Action", "Fantasy"), Arrays.asList("Sunghoo Park"),
            Arrays.asList("Junya Enoki", "Yuma Uchida"),
            "A boy swallows a cursed talisman and enters a shaman's school to locate the demon's remaining parts."));
        return out;
    }

    private static RecommendationEngine.MediaItem starter(
            String imdb, String tmdb, String type, String name, String year, String lang, double rating,
            List<String> genres, List<String> dirs, List<String> cast, String desc) {
        RecommendationEngine.MediaItem m = new RecommendationEngine.MediaItem();
        m.id = imdb;
        m.imdbId = imdb;
        m.tmdbId = tmdb;
        m.type = type;
        m.name = name;
        m.releaseInfo = year;
        m.year = RecommendationEngine.extractYear(year, "");
        m.lang = lang;
        m.imdbRating = rating;
        m.genres = new ArrayList<>(genres);
        m.directors = new ArrayList<>(dirs);
        m.cast = new ArrayList<>(cast);
        m.description = desc;
        m.poster = "https://images.metahub.space/poster/small/" + imdb + "/img";
        m.background = "https://images.metahub.space/background/medium/" + imdb + "/img";
        m.sourceTag = "local";
        m.curated = true;
        return m;
    }

    /**
     * Returns an ML-ranked HomeFeed.
     * - allowNetwork=false: instant (<10ms) using cached live pool + local curated catalog.
     * - allowNetwork=true: refreshes live multi-source candidate pool if stale (>6h) or if target languages changed,
     *   and enriches watched/saved IMDb IDs via Cinemeta so cast/director/genre taste learning works on searched titles.
     */
    static final class FeedPayload {
        final RecommendationEngine.HomeFeed feed;
        final String json;
        final boolean cacheHit;

        FeedPayload(RecommendationEngine.HomeFeed feed, String json, boolean cacheHit) {
            this.feed = feed;
            this.json = json;
            this.cacheHit = cacheHit;
        }
    }

    private String stateFingerprint(String progressJson, String savedJson, String eventsJson, String preferredLanguage) {
        String p = progressJson != null ? progressJson : "";
        String s = savedJson != null ? savedJson : "";
        String e = eventsJson != null ? eventsJson : "";
        String l = preferredLanguage != null ? preferredLanguage : "";
        return livePoolVersion + ":" + enrichedMetaCache.size() + ":" + l
            + ":" + p.length() + ":" + p.hashCode()
            + ":" + s.length() + ":" + s.hashCode()
            + ":" + e.length() + ":" + e.hashCode();
    }

    /** Returns memoized feed + serialized JSON in <1ms when neither signals nor live pool changed. */
    FeedPayload recommendWithJson(String progressJson, String savedJson, String eventsJson,
                                  String preferredLanguage, boolean allowNetwork) {
        awaitDiskCache();
        long nowMs = System.currentTimeMillis();
        if (!allowNetwork) {
            String key = stateFingerprint(progressJson, savedJson, eventsJson, preferredLanguage);
            if (key.equals(cachedFeedKey) && cachedFeed != null && !cachedFeedJson.isEmpty()) {
                return new FeedPayload(cachedFeed, cachedFeedJson, true);
            }
        }
        RecommendationEngine.HomeFeed feed = recommendInternal(
            progressJson, savedJson, eventsJson, preferredLanguage, allowNetwork, nowMs);
        String key = stateFingerprint(progressJson, savedJson, eventsJson, preferredLanguage);
        if (key.equals(cachedFeedKey) && cachedFeed != null && !cachedFeedJson.isEmpty()) {
            return new FeedPayload(cachedFeed, cachedFeedJson, true);
        }
        String json = MiniJson.stringify(feed.toJsonMap());
        cachedFeed = feed;
        cachedFeedJson = json;
        cachedFeedKey = key;
        return new FeedPayload(feed, json, false);
    }

    RecommendationEngine.HomeFeed recommend(String progressJson, String savedJson, String eventsJson,
                                            String preferredLanguage, boolean allowNetwork) {
        awaitDiskCache();
        return recommendInternal(progressJson, savedJson, eventsJson, preferredLanguage,
            allowNetwork, System.currentTimeMillis());
    }

    private RecommendationEngine.HomeFeed recommendInternal(
            String progressJson, String savedJson, String eventsJson,
            String preferredLanguage, boolean allowNetwork, long nowMs) {
        List<RecommendationEngine.UserSignal> signals = RecommendationEngine.parseSignalsFromState(
            progressJson, savedJson, eventsJson, nowMs);

        if (allowNetwork) {
            enrichSignalMetadata(signals);
            List<String> targetLangs = inferTargetRegionalLanguages(signals, preferredLanguage);
            List<String> targetGenres = inferTargetGenres(signals);
            String langKey = String.join(",", targetLangs) + "|" + String.join(",", targetGenres);
            boolean fresh = !livePool.isEmpty()
                && (nowMs - livePoolFetchedAtMs) < LIVE_CACHE_TTL_MS
                && langKey.equals(livePoolLangKey);
            if (!fresh) {
                refreshLivePool(targetLangs, targetGenres, nowMs);
                livePoolLangKey = langKey;
            }
        }

        String key = stateFingerprint(progressJson, savedJson, eventsJson, preferredLanguage);
        if (key.equals(cachedFeedKey) && cachedFeed != null) {
            lastFeed = cachedFeed;
            return cachedFeed;
        }

        List<RecommendationEngine.MediaItem> combined = buildCombinedPool(signals);
        RecommendationEngine.HomeFeed feed = RecommendationEngine.buildHomeFeed(
            combined, signals, preferredLanguage, ALL_LANGUAGES, nowMs);
        lastFeed = feed;
        return feed;
    }

    /** Returns top item-item ML similar titles for a movie/series detail view. */
    List<Map<String, Object>> similar(String type, String imdbId, String tmdbId, String title,
                                      String progressJson, String savedJson, String eventsJson,
                                      String preferredLanguage, int limit) {
        awaitDiskCache();
        long nowMs = System.currentTimeMillis();
        String cleanImdb = MediaIdentity.cleanImdb(imdbId);
        String cleanTmdb = MediaIdentity.cleanTmdb(tmdbId);
        String mediaType = "series".equalsIgnoreCase(type) ? "series" : "movie";

        List<RecommendationEngine.UserSignal> signals = RecommendationEngine.parseSignalsFromState(
            progressJson, savedJson, eventsJson, nowMs);
        List<RecommendationEngine.MediaItem> pool = buildCombinedPool(signals);

        RecommendationEngine.MediaItem seed = findInPool(pool, mediaType, cleanImdb, cleanTmdb, title);
        if ((seed == null || seed.genres.isEmpty() || seed.cast.isEmpty()) && !cleanImdb.isEmpty()) {
            RecommendationEngine.MediaItem fetched = fetchCinemetaMeta(mediaType, cleanImdb, null);
            if (fetched != null) {
                if (seed != null) RecommendationEngine.mergeInto(seed, fetched);
                else seed = fetched;
                pool.add(seed);
            }
        }
        if (seed == null) return Collections.emptyList();

        RecommendationEngine.TrainedModel model = lastFeed != null
            ? lastFeed.model
            : RecommendationEngine.train(pool, signals, preferredLanguage, nowMs);
        List<RecommendationEngine.ScoredItem> sims = RecommendationEngine.similarTo(
            seed, pool, model, nowMs, limit);
        List<Map<String, Object>> out = new ArrayList<>(sims.size());
        for (RecommendationEngine.ScoredItem si : sims) {
            out.add(si.item.toClientMap(si.matchPercent / 100.0, si.badge, si.reason));
        }
        return out;
    }

    private List<RecommendationEngine.MediaItem> buildCombinedPool(List<RecommendationEngine.UserSignal> signals) {
        List<RecommendationEngine.MediaItem> combined = new ArrayList<>(localCatalog.size() + livePool.size() + 32);
        for (RecommendationEngine.MediaItem m : localCatalog) combined.add(cloneLite(m));
        for (RecommendationEngine.MediaItem m : livePool) combined.add(cloneLite(m));
        for (RecommendationEngine.MediaItem m : enrichedMetaCache.values()) combined.add(cloneLite(m));
        for (RecommendationEngine.UserSignal sig : signals) {
            if (sig.snapshot != null) combined.add(cloneLite(sig.snapshot));
        }
        return combined;
    }

    private static RecommendationEngine.MediaItem findInPool(
            List<RecommendationEngine.MediaItem> pool, String type, String imdb, String tmdb, String title) {
        for (RecommendationEngine.MediaItem m : pool) {
            if (!m.type.equals(type)) continue;
            if (!imdb.isEmpty() && imdb.equals(m.imdbId)) return m;
            if (!tmdb.isEmpty() && tmdb.equals(m.tmdbId)) return m;
        }
        if (title != null && !title.trim().isEmpty()) {
            String lo = title.trim().toLowerCase(Locale.ROOT);
            for (RecommendationEngine.MediaItem m : pool) {
                if (m.type.equals(type) && m.name.toLowerCase(Locale.ROOT).equals(lo)) return m;
            }
        }
        return null;
    }

    // ==================== Watch-History Metadata Enrichment ====================

    private void enrichSignalMetadata(List<RecommendationEngine.UserSignal> signals) {
        Set<String> toFetch = new LinkedHashSet<>();
        Map<String, String> typeByImdb = new HashMap<>();
        Map<String, String> knownLang = new HashMap<>();

        Set<String> localImdbs = new HashSet<>();
        for (RecommendationEngine.MediaItem m : localCatalog) {
            if (!m.imdbId.isEmpty() && !m.genres.isEmpty() && !m.cast.isEmpty()) localImdbs.add(m.imdbId);
        }
        for (RecommendationEngine.UserSignal sig : signals) {
            String imdb = sig.imdbId;
            if (imdb.isEmpty() || localImdbs.contains(imdb) || enrichedMetaCache.containsKey(imdb)) continue;
            if (sig.snapshot != null && !sig.snapshot.genres.isEmpty() && !sig.snapshot.cast.isEmpty()) continue;
            toFetch.add(imdb);
            typeByImdb.put(imdb, sig.type);
            if (sig.snapshot != null && !sig.snapshot.lang.isEmpty()) knownLang.put(imdb, sig.snapshot.lang);
            if (toFetch.size() >= 10) break;
        }
        if (toFetch.isEmpty()) return;

        List<Future<?>> futures = new ArrayList<>();
        for (String imdb : toFetch) {
            futures.add(FETCH_POOL.submit(() -> {
                RecommendationEngine.MediaItem m = fetchCinemetaMeta(
                    typeByImdb.getOrDefault(imdb, "movie"), imdb, knownLang.get(imdb));
                if (m != null) enrichedMetaCache.put(imdb, m);
            }));
        }
        for (Future<?> f : futures) {
            try { f.get(3500, TimeUnit.MILLISECONDS); } catch (Exception ignored) {}
        }
    }

    // ==================== Multi-Source Live Candidate Refresh ====================

    private void refreshLivePool(List<String> targetLangs, List<String> targetGenres, long nowMs) {
        List<Callable<List<RecommendationEngine.MediaItem>>> tasks = new ArrayList<>();

        // 1. Fast Cinemeta core catalogs (~130ms each, rich cast/director/popularities!)
        tasks.add(() -> fetchCinemetaCatalog(CINE + "catalog/movie/top.json", "movie", "cinemeta"));
        tasks.add(() -> fetchCinemetaCatalog(CINE + "catalog/movie/imdbRating.json", "movie", "cinemeta"));
        tasks.add(() -> fetchCinemetaCatalog(CINE + "catalog/series/top.json", "series", "cinemeta"));
        tasks.add(() -> fetchCinemetaCatalog(CINE + "catalog/series/top/genre=Animation.json", "series", "cinemeta"));

        // 2. Dynamic genre catalogs matching the user's learned top genres
        int gAdded = 0;
        for (String g : targetGenres) {
            if (gAdded >= 2) break;
            String enc = encodeUrl(g);
            tasks.add(() -> fetchCinemetaCatalog(CINE + "catalog/movie/top/genre=" + enc + ".json", "movie", "cinemeta"));
            gAdded++;
        }

        // 3. Real OTT Streaming Catalogs (JioHotstar Indian releases, Netflix, Prime Video, Crunchyroll)
        tasks.add(() -> fetchCinemetaCatalog(STREAMING_CAT + "jhs/catalog/movie/jhs.json", "movie", "jhs"));
        tasks.add(() -> fetchCinemetaCatalog(STREAMING_CAT + "nfx/catalog/movie/nfx.json", "movie", "nfx"));
        tasks.add(() -> fetchCinemetaCatalog(STREAMING_CAT + "amp/catalog/movie/amp.json", "movie", "amp"));
        tasks.add(() -> fetchCinemetaCatalog(STREAMING_CAT + "cru/catalog/series/cru.json", "series", "cru"));

        // 4. Wikidata + Cinemeta fresh regional new releases (previous and current year, date <= NOW(), sitelinks >= 4)
        for (int i = 0; i < targetLangs.size() && i < 2; i++) {
            String lang = targetLangs.get(i);
            if (WIKIDATA_LANG_QID.containsKey(lang)) {
                tasks.add(() -> fetchWikidataRegionalReleases(lang, nowMs));
            }
        }

        List<Future<List<RecommendationEngine.MediaItem>>> futures = new ArrayList<>(tasks.size());
        for (Callable<List<RecommendationEngine.MediaItem>> task : tasks) {
            futures.add(FETCH_POOL.submit(task));
        }

        Map<String, RecommendationEngine.MediaItem> merged = new LinkedHashMap<>();
        long deadline = System.currentTimeMillis() + 5500L;
        for (Future<List<RecommendationEngine.MediaItem>> f : futures) {
            long rem = Math.max(200L, deadline - System.currentTimeMillis());
            try {
                List<RecommendationEngine.MediaItem> batch = f.get(rem, TimeUnit.MILLISECONDS);
                if (batch == null) continue;
                for (RecommendationEngine.MediaItem m : batch) {
                    if (m == null) continue;
                    String k = m.canonicalKey();
                    RecommendationEngine.MediaItem ex = merged.get(k);
                    if (ex == null) merged.put(k, m);
                    else RecommendationEngine.mergeInto(ex, m);
                }
            } catch (Exception ignored) {}
        }

        if (!merged.isEmpty()) {
            List<RecommendationEngine.MediaItem> next = new ArrayList<>(merged.values());
            synchronized (poolLock) {
                this.livePool = next;
                this.livePoolFetchedAtMs = nowMs;
                this.livePoolVersion++;
            }
            FETCH_POOL.execute(() -> saveDiskCache(next, nowMs));
        }
    }

    static List<RecommendationEngine.MediaItem> parseCinemetaMetas(String json, String defaultType, String sourceTag) {
        Map<String, Object> root = MiniJson.asObject(MiniJson.parse(json));
        List<Object> metas = root != null ? MiniJson.asArray(root.get("metas")) : null;
        if (metas == null) return Collections.emptyList();
        List<RecommendationEngine.MediaItem> out = new ArrayList<>(metas.size());
        for (Object o : metas) {
            RecommendationEngine.MediaItem m = RecommendationEngine.fromMap(
                MiniJson.asObject(o), defaultType, sourceTag);
            if (m != null) out.add(m);
        }
        return out;
    }

    private List<RecommendationEngine.MediaItem> fetchCinemetaCatalog(String url, String defaultType, String sourceTag) {
        try {
            String json = StreamBackend.httpGet(url, null, 2500, 4200, 1_500_000);
            return parseCinemetaMetas(json, defaultType, sourceTag);
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
    }

    private RecommendationEngine.MediaItem fetchCinemetaMeta(String type, String imdb, String knownLang) {
        try {
            String json = StreamBackend.httpGet(CINE + "meta/" + type + "/" + imdb + ".json",
                null, 2000, 3000, 350_000);
            Map<String, Object> root = MiniJson.asObject(MiniJson.parse(json));
            Map<String, Object> meta = root != null ? MiniJson.asObject(root.get("meta")) : null;
            RecommendationEngine.MediaItem m = RecommendationEngine.fromMap(meta, type, "cinemeta_meta");
            if (m != null && m.lang.isEmpty() && knownLang != null && !knownLang.isEmpty()) {
                String canon = StreamSniffer.canonicalLanguage(knownLang);
                if (canon != null) m.lang = canon;
            }
            return m;
        } catch (IOException ignored) {
            return null;
        }
    }

    private List<RecommendationEngine.MediaItem> fetchWikidataRegionalReleases(String language, long nowMs) {
        String qid = WIKIDATA_LANG_QID.get(language);
        if (qid == null) return Collections.emptyList();
        int curYear = RecommendationEngine.extractYear(
            java.time.Instant.ofEpochMilli(nowMs).toString(), "");
        if (curYear < 2024) curYear = 2026;
        int minYear = curYear - 1;

        String sparql = "SELECT ?imdb ?sitelinks WHERE { "
            + "?item wdt:P31 wd:Q11424; wdt:P364 wd:" + qid + "; wdt:P345 ?imdb; wdt:P577 ?date; wikibase:sitelinks ?sitelinks. "
            + "FILTER(?date <= NOW() && YEAR(?date) >= " + minYear + " && ?sitelinks >= 4) "
            + "} ORDER BY DESC(?date) DESC(?sitelinks) LIMIT 18";

        try {
            String url = "https://query.wikidata.org/sparql?format=json&query=" + encodeUrl(sparql);
            Map<String, String> hdr = new LinkedHashMap<>();
            hdr.put("Accept", "application/sparql-results+json");
            hdr.put("User-Agent", "FreedooomTV/2.0 (Android TV)");
            String json = StreamBackend.httpGet(url, hdr, 2500, 4200, 128_000);
            Map<String, Integer> imdbSitelinks = parseWikidataReleases(json);
            if (imdbSitelinks.isEmpty()) return Collections.emptyList();

            List<Future<RecommendationEngine.MediaItem>> metaFutures = new ArrayList<>();
            int count = 0;
            for (Map.Entry<String, Integer> e : imdbSitelinks.entrySet()) {
                if (count++ >= 12) break;
                String tid = e.getKey();
                int sl = e.getValue();
                metaFutures.add(FETCH_POOL.submit(() -> {
                    RecommendationEngine.MediaItem m = fetchCinemetaMeta("movie", tid, language);
                    if (m != null) {
                        m.lang = language;
                        m.sitelinks = Math.max(m.sitelinks, sl);
                        m.sourceTag = "wikidata";
                    }
                    return m;
                }));
            }
            List<RecommendationEngine.MediaItem> out = new ArrayList<>();
            for (Future<RecommendationEngine.MediaItem> mf : metaFutures) {
                try {
                    RecommendationEngine.MediaItem m = mf.get(2400, TimeUnit.MILLISECONDS);
                    if (m != null) out.add(m);
                } catch (Exception ignored) {}
            }
            return out;
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
    }

    static Map<String, Integer> parseWikidataReleases(String json) {
        Map<String, Integer> out = new LinkedHashMap<>();
        Map<String, Object> root = MiniJson.asObject(MiniJson.parse(json));
        Map<String, Object> results = root != null ? MiniJson.asObject(root.get("results")) : null;
        List<Object> bindings = results != null ? MiniJson.asArray(results.get("bindings")) : null;
        if (bindings == null) return out;
        for (Object item : bindings) {
            Map<String, Object> row = MiniJson.asObject(item);
            if (row == null) continue;
            Map<String, Object> imdbObj = MiniJson.asObject(row.get("imdb"));
            Map<String, Object> slObj = MiniJson.asObject(row.get("sitelinks"));
            String imdb = MediaIdentity.cleanImdb(MiniJson.str(imdbObj, "value"));
            int sl = MiniJson.numInt(slObj, "value", 4);
            if (!imdb.isEmpty()) {
                out.put(imdb, Math.max(sl, out.getOrDefault(imdb, 0)));
            }
        }
        return out;
    }

    private List<String> inferTargetRegionalLanguages(List<RecommendationEngine.UserSignal> signals,
                                                      String preferredLanguage) {
        Map<String, Double> scores = new LinkedHashMap<>();
        String pref = StreamSniffer.canonicalLanguage(preferredLanguage);
        if (pref != null && WIKIDATA_LANG_QID.containsKey(pref)) {
            scores.put(pref, 3.0);
        }
        Map<String, RecommendationEngine.MediaItem> localByImdb = new HashMap<>();
        for (RecommendationEngine.MediaItem m : localCatalog) {
            if (!m.imdbId.isEmpty()) localByImdb.put(m.imdbId, m);
        }
        for (RecommendationEngine.UserSignal sig : signals) {
            if (sig.label <= 0) continue;
            String lang = "";
            if (sig.snapshot != null && !sig.snapshot.lang.isEmpty()) lang = sig.snapshot.lang;
            else if (localByImdb.containsKey(sig.imdbId)) lang = localByImdb.get(sig.imdbId).lang;
            else if (enrichedMetaCache.containsKey(sig.imdbId)) lang = enrichedMetaCache.get(sig.imdbId).lang;
            if (!lang.isEmpty() && WIKIDATA_LANG_QID.containsKey(lang)) {
                scores.put(lang, scores.getOrDefault(lang, 0.0) + sig.label * sig.weight);
            }
        }
        List<Map.Entry<String, Double>> sorted = new ArrayList<>(scores.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : sorted) {
            out.add(e.getKey());
            if (out.size() >= 2) break;
        }
        // Default regional Indian discovery when cold-start (Telugu + Hindi) so Indian cinema stays fresh
        if (out.isEmpty()) {
            out.add("Telugu");
            out.add("Hindi");
        } else if (out.size() == 1) {
            String backup = "Hindi".equals(out.get(0)) ? "Telugu" : "Hindi";
            out.add(backup);
        }
        return out;
    }

    private List<String> inferTargetGenres(List<RecommendationEngine.UserSignal> signals) {
        Map<String, Double> counts = new HashMap<>();
        Map<String, RecommendationEngine.MediaItem> byImdb = new HashMap<>();
        for (RecommendationEngine.MediaItem m : localCatalog) {
            if (!m.imdbId.isEmpty()) byImdb.put(m.imdbId, m);
        }
        byImdb.putAll(enrichedMetaCache);
        for (RecommendationEngine.UserSignal sig : signals) {
            if (sig.label <= 0) continue;
            RecommendationEngine.MediaItem m = byImdb.get(sig.imdbId);
            if (m == null) m = sig.snapshot;
            if (m == null) continue;
            for (String g : m.genres) {
                counts.put(g, counts.getOrDefault(g, 0.0) + sig.label * sig.weight);
            }
        }
        List<Map.Entry<String, Double>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : sorted) {
            out.add(e.getKey());
            if (out.size() >= 2) break;
        }
        if (out.isEmpty()) {
            out.add("Action");
            out.add("Thriller");
        }
        return out;
    }

    // ==================== Lightweight Disk Cache ====================

    private void loadDiskCache() {
        if (cacheDir == null) return;
        File f = new File(cacheDir, "rec_pool_cache.json");
        if (!f.isFile() || f.length() <= 2 || f.length() > 6_000_000L) return;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int read = 0;
            while (read < buf.length) {
                int n = in.read(buf, read, buf.length - read);
                if (n <= 0) break;
                read += n;
            }
            Map<String, Object> root = MiniJson.asObject(MiniJson.parse(new String(buf, 0, read, StandardCharsets.UTF_8)));
            if (root == null) return;
            long ts = MiniJson.numLong(root, "fetchedAt", 0L);
            if (System.currentTimeMillis() - ts > META_CACHE_TTL_MS) return;
            List<Object> items = MiniJson.asArray(root.get("items"));
            if (items == null || items.isEmpty()) return;
            List<RecommendationEngine.MediaItem> loaded = new ArrayList<>(items.size());
            for (Object o : items) {
                Map<String, Object> mo = MiniJson.asObject(o);
                RecommendationEngine.MediaItem m = RecommendationEngine.fromMap(
                    mo, MiniJson.str(mo, "type"), MiniJson.str(mo, "_src"));
                if (m != null) loaded.add(m);
            }
            if (!loaded.isEmpty()) {
                synchronized (poolLock) {
                    this.livePool = loaded;
                    this.livePoolFetchedAtMs = ts;
                    this.livePoolVersion++;
                }
            }
        } catch (Exception ignored) {}
    }

    private void saveDiskCache(List<RecommendationEngine.MediaItem> pool, long nowMs) {
        if (cacheDir == null || pool.isEmpty()) return;
        try {
            if (!cacheDir.exists()) cacheDir.mkdirs();
            List<Map<String, Object>> serialized = new ArrayList<>(Math.min(400, pool.size()));
            for (RecommendationEngine.MediaItem m : pool) {
                if (serialized.size() >= 400) break;
                Map<String, Object> map = m.toClientMap(0, "", "");
                map.put("_src", m.sourceTag);
                if (m.popularity > 0) map.put("popularity", m.popularity);
                if (m.trakt > 0 || m.moviedbPop > 0) {
                    Map<String, Object> pops = new LinkedHashMap<>();
                    if (m.trakt > 0) pops.put("trakt", m.trakt);
                    if (m.moviedbPop > 0) pops.put("moviedb", m.moviedbPop);
                    map.put("popularities", pops);
                }
                if (m.sitelinks > 0) map.put("sitelinks", m.sitelinks);
                serialized.add(map);
            }
            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("fetchedAt", nowMs);
            wrapper.put("items", serialized);
            byte[] bytes = MiniJson.stringify(wrapper).getBytes(StandardCharsets.UTF_8);
            File tmp = new File(cacheDir, "rec_pool_cache.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            File dst = new File(cacheDir, "rec_pool_cache.json");
            if (!tmp.renameTo(dst)) {
                try (FileOutputStream out = new FileOutputStream(dst)) { out.write(bytes); }
                tmp.delete();
            }
        } catch (Exception ignored) {}
    }

    private static RecommendationEngine.MediaItem cloneLite(RecommendationEngine.MediaItem src) {
        RecommendationEngine.MediaItem c = new RecommendationEngine.MediaItem();
        c.id = src.id;
        c.imdbId = src.imdbId;
        c.tmdbId = src.tmdbId;
        c.type = src.type;
        c.name = src.name;
        c.releaseInfo = src.releaseInfo;
        c.year = src.year;
        c.released = src.released;
        c.releasedEpochMs = src.releasedEpochMs;
        c.runtime = src.runtime;
        c.runtimeMin = src.runtimeMin;
        c.imdbRating = src.imdbRating;
        c.lang = src.lang;
        c.inferredLang = src.inferredLang;
        c.country = src.country;
        c.genres = new ArrayList<>(src.genres);
        c.directors = new ArrayList<>(src.directors);
        c.cast = new ArrayList<>(src.cast);
        c.description = src.description;
        c.poster = src.poster;
        c.background = src.background;
        c.popularity = src.popularity;
        c.trakt = src.trakt;
        c.moviedbPop = src.moviedbPop;
        c.sitelinks = src.sitelinks;
        c.sourceTag = src.sourceTag;
        c.curated = src.curated;
        return c;
    }

    private static String encodeUrl(String s) {
        try { return URLEncoder.encode(s, StandardCharsets.UTF_8.name()); }
        catch (Exception e) { return s; }
    }
}
