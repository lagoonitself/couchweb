package com.freedooom.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Staged parallel direct-HTTP 4K backend resolver with warm shared thread pools,
 * predictive detail-page/next-episode prefetch, in-flight attachment, and 3-minute LRU cache.
 *
 * Only verified, seekable UHD with confirmed audio can finish the search immediately.
 * Otherwise the upgrade budget bounds the wait for alternatives, with a hard deadline
 * when no seekable, matching result has arrived.
 */
final class BackendResolver {
    static final long WIDEN_DELAY_MS = 850L;
    static final long FAST_SETTLE_MS = 120L;
    static final long UPGRADE_4K_WAIT_MS = 650L;
    static final long MAX_UPGRADE_WALL_MS = 3500L;
    static final long HARD_DEADLINE_MS = 15000L;
    static final long PREFETCH_CACHE_TTL_MS = 3 * 60 * 1000L;
    private static final int MAX_CACHED_OUTCOMES = 8;

    // Shared warm daemon pools eliminate spawning 17 OS threads per Play on 4-core Android TVs
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(1);
    private static ThreadFactory daemonFactory(String prefix) {
        return r -> {
            Thread t = new Thread(r, prefix + THREAD_SEQ.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
    }
    private static final ExecutorService SHARED_PROVIDER_POOL =
        Executors.newCachedThreadPool(daemonFactory("freedooom-prov-"));
    private static final ExecutorService SHARED_VERIFY_POOL =
        Executors.newFixedThreadPool(24, daemonFactory("freedooom-vfy-"));
    private static final ScheduledExecutorService SHARED_TIMER =
        Executors.newScheduledThreadPool(2, daemonFactory("freedooom-tmr-"));

    static final class Progress {
        final long attemptId;
        final String headline;
        final String detail;
        final int candidateCount;
        final StreamSniffer.StreamInfo bestSoFar;
        final List<StreamSniffer.StreamInfo> streams;

        Progress(long attemptId, String headline, String detail, int candidateCount, StreamSniffer.StreamInfo bestSoFar) {
            this(attemptId, headline, detail, candidateCount, bestSoFar, Collections.emptyList());
        }

        Progress(long attemptId, String headline, String detail, int candidateCount,
                 StreamSniffer.StreamInfo bestSoFar, List<StreamSniffer.StreamInfo> streams) {
            this.attemptId = attemptId;
            this.headline = headline;
            this.detail = detail;
            this.candidateCount = candidateCount;
            this.bestSoFar = bestSoFar;
            this.streams = streams != null ? streams : Collections.emptyList();
        }
    }

    static final class Outcome {
        final long attemptId;
        final MediaIdentity identity;
        final List<StreamSniffer.StreamInfo> streams;
        final List<StreamSniffer.SubtitleTrack> subtitles;
        final boolean languageFallback;
        final StreamSniffer.AudioEvidence topEvidence;
        final List<String> availableLanguages;
        final long elapsedMs;
        final boolean warmHit;
        final String searchDetails;
        final Set<String> completedProviders;

        List<StreamSniffer.StreamInfo> playbackQueue() {
            return StreamSniffer.playbackQueue(streams, identity.requestedLanguage, identity.originalLanguage);
        }

        boolean needsExtendedSearch() {
            for (StreamSniffer.StreamInfo s : playbackQueue()) {
                if (s.containerVerifiedDims
                        && StreamSniffer.meetsFullHdMinimum(s.maxWidth, s.maxHeight)
                        && !StreamSniffer.overHostSpeedCap(s)
                        && s.audioEvidence(identity.requestedLanguage, identity.originalLanguage)
                            == StreamSniffer.AudioEvidence.CONFIRMED) return false;
            }
            return true;
        }

        Outcome(long attemptId, MediaIdentity identity, List<StreamSniffer.StreamInfo> streams,
                List<StreamSniffer.SubtitleTrack> subtitles, boolean languageFallback,
                StreamSniffer.AudioEvidence topEvidence, List<String> availableLanguages,
                long elapsedMs, boolean warmHit, String searchDetails, Set<String> completedProviders) {
            this.attemptId = attemptId;
            this.identity = identity;
            this.streams = streams;
            this.subtitles = subtitles;
            this.languageFallback = languageFallback;
            this.topEvidence = topEvidence;
            this.availableLanguages = availableLanguages;
            this.elapsedMs = elapsedMs;
            this.warmHit = warmHit;
            this.searchDetails = searchDetails;
            this.completedProviders = Collections.unmodifiableSet(new java.util.HashSet<>(completedProviders));
        }
    }

    interface Listener {
        void onProgress(Progress progress);
        void onComplete(Outcome outcome);
    }

    /** Hears how every provider answered; the apps write it to their activity log. */
    interface ProviderListener {
        void onProvider(String name, String result, String reason, int streams, long elapsedMs, boolean prefetch);
    }

    static volatile ProviderListener providerListener;

    private static void report(String name, String result, String reason, int streams, long elapsedMs, boolean prefetch) {
        ProviderListener l = providerListener;
        if (l != null) l.onProvider(name, result, reason, streams, elapsedMs, prefetch);
    }

    interface SubtitleFetcher {
        List<StreamSniffer.SubtitleTrack> fetch(MediaIdentity identity);
    }

    private static final class CachedOutcome {
        final Outcome outcome;
        final long savedAtMs;

        CachedOutcome(Outcome outcome, long savedAtMs) {
            this.outcome = outcome;
            this.savedAtMs = savedAtMs;
        }
    }

    private volatile List<StreamBackend.Provider> providers;
    private final ProviderHealth health;
    private final SubtitleFetcher subtitleFetcher;
    private final long widenDelayMs;
    private final long fastSettleMs;
    private final long upgradeWaitMs;
    private final long hardDeadlineMs;
    private final AtomicLong attemptSeq = new AtomicLong(0L);
    private final Map<String, CachedOutcome> resolvedCache = new LinkedHashMap<>(16, 0.75f, true);
    private volatile Attempt activeAttempt;
    private volatile Attempt prefetchAttempt;
    private volatile Attempt refreshAttempt;

    // A separate, bounded pass keeps playback and next-episode prefetch independent.
    void refresh(MediaIdentity id, List<StreamSniffer.StreamInfo> existing,
                 List<StreamSniffer.SubtitleTrack> subtitles, Listener listener) {
        refresh(id, existing, subtitles, Collections.emptySet(), listener);
    }

    // After an early winner, finish discovery without repeating completed
    // listings or immediately hitting a server that already returned an error.
    void refresh(MediaIdentity id, List<StreamSniffer.StreamInfo> existing,
                 List<StreamSniffer.SubtitleTrack> subtitles, Set<String> completed, Listener listener) {
        cancelRefresh();
        Attempt pass = new Attempt(attemptSeq.incrementAndGet(), id, listener, cacheKey(id), false);
        pass.refresh = true;
        pass.completedProviders.addAll(completed);
        pass.seed(existing, subtitles);
        refreshAttempt = pass;
        pass.run();
    }

    private void cancelRefresh() {
        Attempt pass = refreshAttempt;
        refreshAttempt = null;
        if (pass != null) pass.cancel();
    }

    BackendResolver(List<StreamBackend.Provider> providers, ProviderHealth health) {
        this(providers, health, StreamBackend::fetchOpenSubtitles,
            WIDEN_DELAY_MS, FAST_SETTLE_MS, UPGRADE_4K_WAIT_MS, HARD_DEADLINE_MS);
    }

    BackendResolver(List<StreamBackend.Provider> providers, ProviderHealth health, SubtitleFetcher subtitleFetcher,
                    long widenDelayMs, long fastSettleMs, long upgradeWaitMs, long hardDeadlineMs) {
        this.providers = new ArrayList<>(providers);
        this.health = health != null ? health : new ProviderHealth();
        this.subtitleFetcher = subtitleFetcher;
        this.widenDelayMs = widenDelayMs;
        this.fastSettleMs = fastSettleMs;
        this.upgradeWaitMs = upgradeWaitMs;
        this.hardDeadlineMs = hardDeadlineMs;
    }

    /** Hot-swaps the provider list (e.g. after a validated remote backends.json refresh) and clears stale cache entries. */
    void setProviders(List<StreamBackend.Provider> next) {
        if (next == null || next.isEmpty()) return;
        this.providers = Collections.unmodifiableList(new ArrayList<>(next));
        clearCache();
    }

    void clearCache() {
        synchronized (resolvedCache) {
            resolvedCache.clear();
        }
    }

    private static String cacheKey(MediaIdentity id) {
        if (id == null) return "";
        // Runtime is part of the key: an outcome resolved without it skipped the wrong-film runtime check.
        return id.progressKey() + "|" + id.requestedLanguage.toLowerCase(java.util.Locale.ROOT)
            + "|" + id.originalLanguage.toLowerCase(java.util.Locale.ROOT)
            + "|" + id.runtimeMinutes + (StreamSniffer.allow720p() ? "|720" : "");
    }

    /** Silently pre-resolves & verifies 4K streams in the background (detail screen / upcoming episode). */
    void prefetch(MediaIdentity identity) {
        if (identity == null) return;
        String key = cacheKey(identity);
        if (key.isEmpty()) return;
        if (getFreshCached(key) != null) return;
        Attempt running = prefetchAttempt;
        if (running != null && !running.done.get() && key.equals(running.cacheKey)) return;
        cancelPrefetch();
        long id = attemptSeq.incrementAndGet();
        Attempt attempt = new Attempt(id, identity, null, key, true);
        prefetchAttempt = attempt;
        attempt.run();
    }

    void cancelPrefetch() {
        Attempt p = prefetchAttempt;
        prefetchAttempt = null;
        if (p != null) p.cancel();
    }

    void invalidateCache(MediaIdentity identity) {
        if (identity == null) return;
        synchronized (resolvedCache) {
            resolvedCache.remove(cacheKey(identity));
        }
    }

    private Outcome getFreshCached(String key) {
        long now = System.currentTimeMillis();
        synchronized (resolvedCache) {
            CachedOutcome entry = resolvedCache.get(key);
            if (entry == null) return null;
            StreamSniffer.StreamInfo best = entry.outcome.streams.get(0);
            MediaIdentity id = entry.outcome.identity;
            boolean completeMatch = best.idealFor(id.requestedLanguage, id.originalLanguage);
            if (now - entry.savedAtMs > (completeMatch ? PREFETCH_CACHE_TTL_MS : 15000L)) {
                resolvedCache.remove(key);
                return null;
            }
            // Drop stale cache if its top stream was marked dead
            if (health.isUrlDead(best.url) || health.isMislabeledAudio(id.canonicalTitleId(), best.url)) {
                resolvedCache.remove(key);
                return null;
            }
            List<StreamSniffer.StreamInfo> live = filterLiveStreams(entry.outcome.streams);
            live.removeIf(s -> health.isMislabeledAudio(entry.outcome.identity.canonicalTitleId(), s.url));
            if (live.isEmpty()) return null;
            StreamSniffer.RankedResult ranked = StreamSniffer.rankStreams(live, id.requestedLanguage, id.originalLanguage);
            return new Outcome(entry.outcome.attemptId, id, ranked.streams, entry.outcome.subtitles,
                ranked.languageFallback, ranked.topEvidence, ranked.availableLanguages, 0L, true, "", entry.outcome.completedProviders);
        }
    }

    private void putCached(String key, Outcome outcome) {
        if (key == null || key.isEmpty() || outcome == null || outcome.streams.isEmpty()) return;
        synchronized (resolvedCache) {
            resolvedCache.put(key, new CachedOutcome(outcome, System.currentTimeMillis()));
            while (resolvedCache.size() > MAX_CACHED_OUTCOMES) {
                Iterator<String> it = resolvedCache.keySet().iterator();
                if (it.hasNext()) { it.next(); it.remove(); }
            }
        }
    }

    long start(MediaIdentity identity, Listener listener) {
        cancelActive();
        String key = cacheKey(identity);

        // 1. Instant ~0ms hit from completed predictive prefetch cache (async dispatch so start() returns attemptId first)
        Outcome cached = getFreshCached(key);
        if (cached != null && cached.streams.get(0).idealFor(identity.requestedLanguage, identity.originalLanguage)) {
            cancelPrefetch();
            return deliverCached(identity, listener, cached);
        }

        // 2. Seamless in-flight attachment: reuse an already-running prefetch for this exact title/audio!
        Attempt pf = prefetchAttempt;
        if (pf != null && key.equals(pf.cacheKey)) {
            prefetchAttempt = null;
            if (pf.attachListener(listener)) {
                activeAttempt = pf;
                return pf.attemptId;
            }
            // Race: prefetch just finished while attaching -> serve cached immediately
            cached = getFreshCached(key);
            if (cached != null && cached.streams.get(0).idealFor(identity.requestedLanguage, identity.originalLanguage)) {
                return deliverCached(identity, listener, cached);
            }
        } else {
            cancelPrefetch();
        }

        long id = attemptSeq.incrementAndGet();
        Attempt attempt = new Attempt(id, identity, listener, key, false);
        // Partial prefetch is a fallback, never the end of a new search.
        if (cached != null) attempt.seed(cached.streams, cached.subtitles);
        activeAttempt = attempt;
        attempt.run();
        return id;
    }

    private long deliverCached(MediaIdentity identity, Listener listener, Outcome cached) {
        long id = attemptSeq.incrementAndGet();
        Outcome instant = new Outcome(id, identity, cached.streams, cached.subtitles,
            cached.languageFallback, cached.topEvidence, cached.availableLanguages, 0L, true, "", cached.completedProviders);
        if (listener != null) SHARED_PROVIDER_POOL.execute(() -> listener.onComplete(instant));
        return id;
    }

    private List<StreamSniffer.StreamInfo> filterLiveStreams(List<StreamSniffer.StreamInfo> in) {
        List<StreamSniffer.StreamInfo> out = new ArrayList<>(in.size());
        for (StreamSniffer.StreamInfo s : in) {
            if (s != null && !health.isUrlDead(s.url)
                    && StreamBackend.StremioProvider.expirySeconds(s.url) > System.currentTimeMillis() / 1000L) out.add(s);
        }
        return out;
    }

    void cancel(long attemptId) {
        Attempt a = activeAttempt;
        if (a != null && (attemptId <= 0 || a.attemptId == attemptId)) {
            a.cancel();
            if (activeAttempt == a) activeAttempt = null;
        }
    }

    void cancelActive() {
        cancelRefresh();
        Attempt a = activeAttempt;
        activeAttempt = null;
        if (a != null) a.cancel();
    }

    void playBestNow() {
        Attempt a = activeAttempt;
        if (a != null) a.finishNow();
    }

    boolean isActive() {
        Attempt a = activeAttempt;
        return a != null && !a.done.get();
    }

    /** Refreshes one specific backend (used when a signed stream URL expires mid-playback). */
    List<StreamSniffer.StreamInfo> refreshSingleProvider(String providerId, MediaIdentity identity) {
        if (providerId == null || providerId.isEmpty() || identity == null) return Collections.emptyList();
        for (StreamBackend.Provider p : providers) {
            if (providerId.equals(p.spec().id) && p.spec().supports(identity)) {
                StreamBackend.FetchResult r = p.resolve(identity, health, SHARED_VERIFY_POOL);
                if (!r.failed) {
                    if (r.streams.isEmpty()) health.recordEmpty(p.spec().id, r.elapsedMs);
                    else health.recordSuccess(p.spec().id, r.elapsedMs);
                    return StreamSniffer.rankStreams(r.streams, identity.requestedLanguage, identity.originalLanguage).streams;
                }
                health.recordFailure(p.spec().id);
            }
        }
        return Collections.emptyList();
    }

    private final class Attempt {
        final long attemptId;
        final MediaIdentity identity;
        final String cacheKey;
        volatile Listener listener;
        volatile boolean silentPrefetch;
        boolean refresh;
        final Set<String> completedProviders = new java.util.HashSet<>();
        final long startedAtMs = System.currentTimeMillis();
        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicBoolean widened = new AtomicBoolean(false);
        final AtomicInteger inFlight = new AtomicInteger(0);
        final List<Future<?>> futures = new CopyOnWriteArrayList<>();
        final Map<String, StreamSniffer.StreamInfo> mergedByUrl = new LinkedHashMap<>();
        final List<StreamSniffer.SubtitleTrack> collectedSubs = new CopyOnWriteArrayList<>();
        final Set<String> seenSubUrls = Collections.newSetFromMap(new ConcurrentHashMap<>());
        final List<StreamBackend.Provider> stage1 = new ArrayList<>();
        final List<StreamBackend.Provider> stage2 = new ArrayList<>();
        final Set<String> runningNames = Collections.newSetFromMap(new ConcurrentHashMap<>());
        final Set<String> running4KProviders = Collections.newSetFromMap(new ConcurrentHashMap<>());
        boolean recheckingUhd;
        String recheckedUrl;
        int timeouts;
        int errors;
        int unverified;
        String rememberedId;
        boolean warmHit;
        ScheduledFuture<?> settleTask;
        ScheduledFuture<?> widenTask;
        ScheduledFuture<?> deadlineTask;

        Attempt(long attemptId, MediaIdentity identity, Listener listener, String cacheKey, boolean silentPrefetch) {
            this.attemptId = attemptId;
            this.identity = identity;
            this.listener = listener;
            this.cacheKey = cacheKey;
            this.silentPrefetch = silentPrefetch;
        }

        // A new probe replaces stale seek evidence for an existing URL. Only merge
        // duplicates from the current pass with each other.
        final Set<String> seededUrls = new java.util.HashSet<>();

        void seed(List<StreamSniffer.StreamInfo> streams, List<StreamSniffer.SubtitleTrack> subtitles) {
            for (StreamSniffer.SubtitleTrack track : subtitles) {
                if (seenSubUrls.add(track.url)) collectedSubs.add(track);
            }
            for (StreamSniffer.StreamInfo stream : filterLiveStreams(streams)) {
                if (!health.isMislabeledAudio(identity.canonicalTitleId(), stream.url)) {
                    seededUrls.add(stream.url);
                    mergedByUrl.put(stream.url, stream);
                }
            }
        }

        synchronized boolean attachListener(Listener newListener) {
            if (done.get()) return false;
            this.listener = newListener;
            this.silentPrefetch = false;
            emitProgress(null);
            return true;
        }

        synchronized void run() {
            List<StreamBackend.Provider> eligible = new ArrayList<>();
            for (StreamBackend.Provider p : providers) {
                if (!p.spec().supports(identity) || completedProviders.contains(p.spec().id)) continue;
                if (!refresh && health.isInCooldown(p.spec().id)) continue;
                eligible.add(p);
            }
            if (eligible.isEmpty() && !refresh) {
                for (StreamBackend.Provider p : providers) {
                    if (p.spec().supports(identity)) eligible.add(p);
                }
            }
            if (eligible.isEmpty()) {
                complete();
                return;
            }
            if (refresh) {
                widened.set(true);
                deadlineTask = SHARED_TIMER.schedule(this::complete, 20000L, TimeUnit.MILLISECONDS);
                for (StreamBackend.Provider provider : eligible) launchProvider(provider);
                return;
            }
            rememberedId = health.rememberedProvider(identity.rememberedKey());
            StreamBackend.Provider warmProvider = null;
            if (rememberedId != null) {
                for (StreamBackend.Provider p : eligible) {
                    if (rememberedId.equals(p.spec().id)) {
                        warmProvider = p;
                        break;
                    }
                }
            }
            if (warmProvider != null) {
                // Remembered winners still race the other first-stage UHD providers.
                stage1.add(warmProvider);
                for (StreamBackend.Provider p : eligible) {
                    if (p == warmProvider) continue;
                    if (p.spec().stage <= 1 && p.spec().supports4K && stage1.size() < 7) stage1.add(p);
                    else stage2.add(p);
                }
            } else {
                // Cold Stage 1: race all configured stage-1 backends (fast HLS + 4K direct) in parallel at t=0ms
                for (StreamBackend.Provider p : eligible) {
                    if (p.spec().stage <= 1 && stage1.size() < 7) stage1.add(p);
                    else stage2.add(p);
                }
                if (stage1.isEmpty()) {
                    while (!stage2.isEmpty() && stage1.size() < 2) stage1.add(stage2.remove(0));
                }
            }

            if (subtitleFetcher != null) {
                futures.add(SHARED_PROVIDER_POOL.submit(() -> {
                    if (done.get()) return;
                    List<StreamSniffer.SubtitleTrack> subs = subtitleFetcher.fetch(identity);
                    if (subs != null) {
                        for (StreamSniffer.SubtitleTrack st : subs) {
                            if (st != null && st.url != null && seenSubUrls.add(st.url)) {
                                collectedSubs.add(st);
                            }
                        }
                    }
                }));
            }

            emitProgress(identity.wantsSpecificLanguage()
                ? ("Finding " + identity.requestedLanguage + " stream…")
                : "Finding best quality & audio…");

            for (StreamBackend.Provider p : stage1) launchProvider(p);

            if (!stage2.isEmpty()) {
                widenTask = SHARED_TIMER.schedule(this::widenToStage2, widenDelayMs, TimeUnit.MILLISECONDS);
            }
            deadlineTask = SHARED_TIMER.schedule(this::complete, hardDeadlineMs, TimeUnit.MILLISECONDS);
        }

        private void launchProvider(StreamBackend.Provider p) {
            if (done.get()) return;
            String pid = p.spec().id;
            String pname = p.spec().name;
            runningNames.add(pname);
            if (p.spec().supports4K) running4KProviders.add(pid);
            inFlight.incrementAndGet();
            futures.add(SHARED_PROVIDER_POOL.submit(() -> {
                StreamBackend.FetchResult res = null;
                try {
                    if (!done.get()) {
                        res = p.resolve(identity, health, SHARED_VERIFY_POOL);
                    }
                } catch (Throwable t) {
                    res = new StreamBackend.FetchResult(pid, pname, Collections.emptyList(),
                        Collections.emptyList(), true, System.currentTimeMillis() - startedAtMs).because(t);
                } finally {
                    runningNames.remove(pname);
                    running4KProviders.remove(pid);
                    onProviderDone(p, res);
                }
            }));
        }

        private synchronized void widenToStage2() {
            if (done.get() || !widened.compareAndSet(false, true)) return;
            if (stage2.isEmpty()) return;
            for (StreamBackend.Provider p : stage2) {
                launchProvider(p);
            }
            emitProgress(null);
        }

        private synchronized void onProviderDone(StreamBackend.Provider p, StreamBackend.FetchResult res) {
            if (done.get()) return;
            if (res != null) {
                String result = res.status == StreamBackend.FetchResult.Status.OK && res.streams.isEmpty()
                    ? "empty" : res.status.name().toLowerCase(java.util.Locale.ROOT);
                report(p.spec().name, result, res.reason, res.streams.size(), res.elapsedMs, silentPrefetch);
                if (res.status == StreamBackend.FetchResult.Status.TIMEOUT) timeouts++;
                else if (res.status != StreamBackend.FetchResult.Status.UNVERIFIED) completedProviders.add(p.spec().id);
                if (res.status == StreamBackend.FetchResult.Status.UNVERIFIED) unverified++;
                if (res.failed || res.status == StreamBackend.FetchResult.Status.TIMEOUT) {
                    if (res.failed) errors++;
                    health.recordFailure(p.spec().id);
                } else if (res.streams.isEmpty()) {
                    health.recordEmpty(p.spec().id, res.elapsedMs);
                } else {
                    health.recordSuccess(p.spec().id, res.elapsedMs);
                    if (p.spec().id.equals(rememberedId)) warmHit = true;
                }
                for (StreamSniffer.SubtitleTrack st : res.subtitles) {
                    if (st != null && st.url != null && seenSubUrls.add(st.url)) {
                        collectedSubs.add(st);
                    }
                }
                synchronized (mergedByUrl) {
                    for (StreamSniffer.StreamInfo s : res.streams) {
                        if (s == null || s.url == null) continue;
                        StreamSniffer.StreamInfo prev = mergedByUrl.get(s.url);
                        mergedByUrl.put(s.url, seededUrls.remove(s.url) || prev == null ? s : prev.merge(s));
                    }
                }
            }
            inFlight.decrementAndGet();
            evaluateResults();
        }

        // A server may refuse ranges during the initial burst and accept them
        // moments later. Recheck one confirmed UHD match after that burst, within
        // the existing attempt deadline. Never promote a link on its label alone.
        private void recheckUhd(StreamSniffer.RankedResult ranked) {
            if (recheckedUrl != null || hasIdealMatch(ranked)) return;
            for (StreamSniffer.StreamInfo candidate : ranked.streams) {
                if (candidate.seekStatus != StreamSniffer.SeekStatus.REJECTED
                        || candidate.hls || candidate.dash || candidate.fileSizeBytes <= 65536L
                        || !candidate.isVerified4K() || seededUrls.contains(candidate.url)
                        || StreamSniffer.isKnownUnseekableUrl(candidate.url)
                        || candidate.audioEvidence(identity.requestedLanguage, identity.originalLanguage)
                            != StreamSniffer.AudioEvidence.CONFIRMED) continue;
                recheckedUrl = candidate.url;
                recheckingUhd = true;
                futures.add(SHARED_PROVIDER_POOL.submit(() -> {
                    boolean verified = false;
                    try {
                        Thread.sleep(400L);
                        if (!done.get()) {
                            verified = StreamSniffer.canReadOffset(candidate.url, candidate.headers,
                                candidate.fileSizeBytes, 2000);
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        synchronized (Attempt.this) {
                            recheckingUhd = false;
                            if (!done.get()) {
                                if (verified) {
                                    synchronized (mergedByUrl) {
                                        StreamSniffer.StreamInfo current = mergedByUrl.get(candidate.url);
                                        if (current != null && current.fileSizeBytes == candidate.fileSizeBytes
                                                && current.headers.equals(candidate.headers)) {
                                            mergedByUrl.put(candidate.url, current.withSeekable(true));
                                        }
                                    }
                                }
                                evaluateResults();
                            }
                        }
                    }
                }));
                break;
            }
        }

        private void evaluateResults() {
            int remaining = inFlight.get();
            StreamSniffer.RankedResult ranked = snapshotRanked();
            recheckUhd(ranked);
            if (refresh) {
                emitProgress(null);
                if (remaining == 0 && !recheckingUhd) complete();
                return;
            }
            emitProgress(null);

            if (hasIdealMatch(ranked)) {
                if (remaining == 0) complete();
                else scheduleSettle(ranked.streams.size() > 1 ? fastSettleMs : Math.min(450L, upgradeWaitMs));
                return;
            }
            if (remaining == 0) {
                if (!widened.get() && !stage2.isEmpty()) widenToStage2();
                else if (!recheckingUhd) complete();
                return;
            }
            if (!ranked.streams.isEmpty() && ranked.streams.get(0).containerVerifiedDims
                    && StreamSniffer.meetsFullHdMinimum(ranked.streams.get(0).maxWidth, ranked.streams.get(0).maxHeight)
                    && !StreamSniffer.overHostSpeedCap(ranked.streams.get(0))
                    && ranked.streams.get(0).canPrepare(identity.requestedLanguage, identity.originalLanguage)
                    && ranked.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED) {
                long elapsed = System.currentTimeMillis() - startedAtMs;
                scheduleSettle(Math.max(fastSettleMs, Math.min(upgradeWaitMs, Math.max(fastSettleMs, MAX_UPGRADE_WALL_MS - elapsed))));
            }
        }

        private boolean hasIdealMatch(StreamSniffer.RankedResult ranked) {
            return !ranked.streams.isEmpty() && ranked.streams.get(0).idealFor(
                identity.requestedLanguage, identity.originalLanguage);
        }

        private synchronized void scheduleSettle(long delayMs) {
            if (done.get()) return;
            if (settleTask != null && !settleTask.isDone()) {
                long left = settleTask.getDelay(TimeUnit.MILLISECONDS);
                if (left <= delayMs) return;
                settleTask.cancel(false);
            }
            settleTask = SHARED_TIMER.schedule(this::complete, Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
        }

        private StreamSniffer.RankedResult snapshotRanked() {
            List<StreamSniffer.StreamInfo> copy;
            synchronized (mergedByUrl) {
                copy = filterLiveStreams(new ArrayList<>(mergedByUrl.values()));
                copy.removeIf(stream -> health.isMislabeledAudio(identity.canonicalTitleId(), stream.url));
            }
            return StreamSniffer.rankStreams(copy, identity.requestedLanguage, identity.originalLanguage);
        }

        private void emitProgress(String overrideHeadline) {
            Listener l = listener;
            if (done.get() || l == null || silentPrefetch) return;
            StreamSniffer.RankedResult ranked = snapshotRanked();
            List<StreamSniffer.StreamInfo> queue = StreamSniffer.playbackQueue(ranked.streams,
                identity.requestedLanguage, identity.originalLanguage);
            StreamSniffer.StreamInfo top = queue.isEmpty() ? null : queue.get(0);
            String headline;
            if (overrideHeadline != null) {
                headline = overrideHeadline;
            } else if (top == null) {
                headline = identity.wantsSpecificLanguage()
                    ? ("Finding " + identity.requestedLanguage + " stream…")
                    : "Finding best quality & audio…";
            } else if (top.audioEvidence(identity.requestedLanguage, identity.originalLanguage) == StreamSniffer.AudioEvidence.CONFIRMED) {
                headline = "Ready · " + top.displayBadge(identity.requestedLanguage)
                    + ((!top.isVerified4K() || !top.seekable) && !running4KProviders.isEmpty() ? " · checking for 4K…" : "");
            } else {
                headline = "Ready · " + top.displayBadge("Original") + " · verifying audio…";
            }
            String detail = top != null
                ? (runningNames.isEmpty() ? "Starting playback…" : "Checking for higher quality…")
                : "Checking audio & video quality…";
            l.onProgress(new Progress(attemptId, headline, detail, queue.size(), top, ranked.streams));
        }

        void finishNow() {
            if (done.get()) return;
            StreamSniffer.RankedResult ranked = snapshotRanked();
            if (!StreamSniffer.playbackQueue(ranked.streams, identity.requestedLanguage, identity.originalLanguage).isEmpty()) complete();
        }

        private String searchDetails() {
            int slow = timeouts + inFlight.get();
            List<String> reasons = new ArrayList<>();
            if (slow > 0) reasons.add(slow + " timed out");
            if (errors > 0) reasons.add(errors + " failed");
            if (unverified > 0) reasons.add(unverified + " returned unverified links");
            return reasons.isEmpty() ? "" : "\nProviders · " + String.join(" · ", reasons);
        }

        synchronized void complete() {
            if (!done.compareAndSet(false, true)) return;
            StreamSniffer.RankedResult ranked = snapshotRanked();
            List<StreamSniffer.SubtitleTrack> subs = new ArrayList<>(collectedSubs);
            long elapsed = System.currentTimeMillis() - startedAtMs;
            if (ranked.streams.isEmpty()) {
                for (String name : runningNames) report(name, "no answer", "", 0, elapsed, silentPrefetch);
            }
            cancelTasks();
            Outcome outcome = new Outcome(
                attemptId,
                identity,
                ranked.streams,
                subs,
                ranked.languageFallback,
                ranked.topEvidence,
                ranked.availableLanguages,
                elapsed,
                warmHit, searchDetails(), completedProviders
            );
            if (!StreamSniffer.playbackQueue(ranked.streams, identity.requestedLanguage, identity.originalLanguage).isEmpty()) {
                putCached(cacheKey, outcome);
                // Proactively pre-warm HEAD (0..768 KB) + TAIL (EOF-256 KB MKV Cues) in RAM when prefetch completes
                // so pressing Play starts 4K playback with 0 serial startup network round trips!
                if (silentPrefetch) {
                    StreamSniffer.StreamInfo top = ranked.streams.get(0);
                    if (top != null && top.seekable && ParallelRangeFetcher.shouldAccelerateUrl(top.url, -1L)
                            && !ParallelRangeFetcher.isLoopbackHost(StreamBackend.safeHost(top.url))) {
                        ParallelRangeFetcher.prewarm(top.url, top.headers);
                    }
                }
            }
            if (refreshAttempt == this) refreshAttempt = null;
            if (activeAttempt == this) activeAttempt = null;
            if (prefetchAttempt == this) prefetchAttempt = null;
            Listener l = listener;
            if (l != null && !silentPrefetch) {
                l.onComplete(outcome);
            }
        }

        void cancel() {
            if (!done.compareAndSet(false, true)) return;
            cancelTasks();
        }

        private synchronized void cancelTasks() {
            if (settleTask != null) settleTask.cancel(false);
            if (widenTask != null) widenTask.cancel(false);
            if (deadlineTask != null) deadlineTask.cancel(false);
            for (Future<?> f : futures) f.cancel(true);
        }
    }
}
