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
 * Guarantees:
 *   - Never settles early on 1080p while any 4K-capable backend is still running (strict 4K-first).
 *   - Container/manifest-verified 4K + confirmed audio settles in ~120ms (with brief backup grace).
 *   - Predictive prefetch resolves 4K while the user views details -> 0ms resolve when pressing Play.
 *   - Hard deadline (15s) guarantees honest alternatives without ever hanging.
 */
final class BackendResolver {
    static final long WIDEN_DELAY_MS = 1400L;
    static final long FAST_SETTLE_MS = 120L;
    static final long UPGRADE_4K_WAIT_MS = 11500L;
    static final long MAX_UPGRADE_WALL_MS = 12500L;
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
        Executors.newFixedThreadPool(12, daemonFactory("freedooom-vfy-"));
    private static final ScheduledExecutorService SHARED_TIMER =
        Executors.newScheduledThreadPool(2, daemonFactory("freedooom-tmr-"));

    static final class Progress {
        final long attemptId;
        final String headline;
        final String detail;
        final int candidateCount;
        final StreamSniffer.StreamInfo bestSoFar;

        Progress(long attemptId, String headline, String detail, int candidateCount, StreamSniffer.StreamInfo bestSoFar) {
            this.attemptId = attemptId;
            this.headline = headline;
            this.detail = detail;
            this.candidateCount = candidateCount;
            this.bestSoFar = bestSoFar;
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

        Outcome(long attemptId, MediaIdentity identity, List<StreamSniffer.StreamInfo> streams,
                List<StreamSniffer.SubtitleTrack> subtitles, boolean languageFallback,
                StreamSniffer.AudioEvidence topEvidence, List<String> availableLanguages,
                long elapsedMs, boolean warmHit) {
            this.attemptId = attemptId;
            this.identity = identity;
            this.streams = streams;
            this.subtitles = subtitles;
            this.languageFallback = languageFallback;
            this.topEvidence = topEvidence;
            this.availableLanguages = availableLanguages;
            this.elapsedMs = elapsedMs;
            this.warmHit = warmHit;
        }
    }

    interface Listener {
        void onProgress(Progress progress);
        void onComplete(Outcome outcome);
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

    private final List<StreamBackend.Provider> providers;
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
        cancelRefresh();
        Attempt pass = new Attempt(attemptSeq.incrementAndGet(), id, listener, cacheKey(id), false);
        pass.refresh = true;
        for (StreamSniffer.SubtitleTrack track : subtitles) {
            if (pass.seenSubUrls.add(track.url)) pass.collectedSubs.add(track);
        }
        for (StreamSniffer.StreamInfo stream : filterLiveStreams(existing)) {
            if (!health.isMislabeledAudio(id.canonicalTitleId(), stream.url)) {
                pass.mergedByUrl.put(stream.url, stream);
            }
        }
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

    private static String cacheKey(MediaIdentity id) {
        if (id == null) return "";
        // Runtime is part of the key: an outcome resolved without it skipped the wrong-film runtime check.
        return id.progressKey() + "|" + id.requestedLanguage.toLowerCase(java.util.Locale.ROOT)
            + "|" + id.originalLanguage.toLowerCase(java.util.Locale.ROOT)
            + "|" + id.runtimeMinutes;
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
            boolean completeMatch = best.isVerified4K() && best.seekable
                && entry.outcome.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED;
            if (now - entry.savedAtMs > (completeMatch ? PREFETCH_CACHE_TTL_MS : 15000L)) {
                resolvedCache.remove(key);
                return null;
            }
            // Drop stale cache if its top stream was marked dead
            if (!entry.outcome.streams.isEmpty() && (health.isUrlDead(best.url)
                    || health.isMislabeledAudio(entry.outcome.identity.canonicalTitleId(), best.url))) {
                resolvedCache.remove(key);
                return null;
            }
            return entry.outcome;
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
        if (cached != null) {
            cancelPrefetch();
            long id = attemptSeq.incrementAndGet();
            Outcome instant = new Outcome(id, identity, filterLiveStreams(cached.streams), cached.subtitles,
                cached.languageFallback, cached.topEvidence, cached.availableLanguages, 0L, true);
            if (!instant.streams.isEmpty()) {
                if (listener != null) SHARED_PROVIDER_POOL.execute(() -> listener.onComplete(instant));
                return id;
            }
            invalidateCache(identity);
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
            Outcome justCached = getFreshCached(key);
            if (justCached != null && !justCached.streams.isEmpty()) {
                long id = attemptSeq.incrementAndGet();
                Outcome instant = new Outcome(id, identity, filterLiveStreams(justCached.streams), justCached.subtitles,
                    justCached.languageFallback, justCached.topEvidence, justCached.availableLanguages, 0L, true);
                if (!instant.streams.isEmpty()) {
                    if (listener != null) SHARED_PROVIDER_POOL.execute(() -> listener.onComplete(instant));
                    return id;
                }
            }
        } else {
            cancelPrefetch();
        }

        long id = attemptSeq.incrementAndGet();
        Attempt attempt = new Attempt(id, identity, listener, key, false);
        activeAttempt = attempt;
        attempt.run();
        return id;
    }

    private List<StreamSniffer.StreamInfo> filterLiveStreams(List<StreamSniffer.StreamInfo> in) {
        List<StreamSniffer.StreamInfo> out = new ArrayList<>(in.size());
        for (StreamSniffer.StreamInfo s : in) {
            if (s != null && !health.isUrlDead(s.url)) out.add(s);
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
                if (!p.spec().supports(identity)) continue;
                if (!refresh && health.isInCooldown(p.spec().id)) continue;
                eligible.add(p);
            }
            if (eligible.isEmpty()) {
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
            if (warmProvider != null && warmProvider.spec().supports4K) {
                // Remembered 4K-capable winner gets instant Stage-0 priority
                stage1.add(warmProvider);
                for (StreamBackend.Provider p : eligible) {
                    if (p != warmProvider) stage2.add(p);
                }
            } else if (warmProvider != null) {
                // Remembered 1080p winner (e.g. VegaPlay) STILL races alongside Stage-1 4K backends so 4K is never skipped
                stage1.add(warmProvider);
                for (StreamBackend.Provider p : eligible) {
                    if (p == warmProvider) continue;
                    if (p.spec().stage <= 1 && p.spec().supports4K && stage1.size() < 4) stage1.add(p);
                    else stage2.add(p);
                }
            } else {
                // Cold Stage 1: race all configured stage-1 backends (fast HLS + 4K direct) in parallel at t=0ms
                for (StreamBackend.Provider p : eligible) {
                    if (p.spec().stage <= 1 && stage1.size() < 4) stage1.add(p);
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

            emitProgress(warmProvider != null
                ? ("Connecting to " + warmProvider.spec().name + "…")
                : "Finding verified 4K native stream…");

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
                        Collections.emptyList(), true, System.currentTimeMillis() - startedAtMs);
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
                if (res.failed) {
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
                        mergedByUrl.put(s.url, prev == null ? s : prev.merge(s));
                    }
                }
            }
            int remaining = inFlight.decrementAndGet();
            if (refresh) {
                if (remaining == 0) complete();
                return;
            }

            StreamSniffer.RankedResult ranked = snapshotRanked();
            emitProgress(null);

            if (!ranked.streams.isEmpty()) {
                StreamSniffer.StreamInfo top = ranked.streams.get(0);
                boolean audioOk = ranked.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED
                    || (!identity.wantsSpecificLanguage() && identity.originalLanguage.isEmpty()
                        && ranked.topEvidence != StreamSniffer.AudioEvidence.MISMATCH);
                boolean goodQuality = top.effectiveHeight() >= 720 || top.effectiveHeight() == 0;
                boolean waitingFor4K = !running4KProviders.isEmpty() || (!widened.get() && has4KInStage2());
                if (audioOk && goodQuality) {
                    if (top.isVerified4K() && top.seekable) {
                        // True container/manifest-verified SEEKABLE 4K + confirmed audio! Settle immediately (brief grace if sole stream)
                        long backupWait = (ranked.streams.size() < 2 && remaining > 0)
                            ? Math.min(Math.max(fastSettleMs, 450L), upgradeWaitMs)
                            : fastSettleMs;
                        scheduleSettle(backupWait);
                    } else if (top.is4K() && top.seekable && !waitingFor4K) {
                        scheduleSettle(fastSettleMs);
                    } else if (waitingFor4K) {
                        // Strict seekable-4K-first rule: keep waiting while any 4K-capable backend is still resolving!
                        long elapsed = System.currentTimeMillis() - startedAtMs;
                        long remainingBudget = Math.max(fastSettleMs, Math.min(upgradeWaitMs, MAX_UPGRADE_WALL_MS - elapsed));
                        scheduleSettle(remainingBudget);
                    } else if (warmHit || (remaining == 0 && (widened.get() || stage2.isEmpty()))) {
                        scheduleSettle(fastSettleMs);
                    } else {
                        scheduleSettle(fastSettleMs);
                    }
                }
            }

            if (remaining <= 0) {
                if (!widened.get() && !stage2.isEmpty() && !hasIdealMatch(ranked)) {
                    widenToStage2();
                } else if (inFlight.get() <= 0) {
                    complete();
                }
            }
        }

        private boolean has4KInStage2() {
            for (StreamBackend.Provider p : stage2) if (p.spec().supports4K) return true;
            return false;
        }

        private boolean hasIdealMatch(StreamSniffer.RankedResult ranked) {
            if (ranked.streams.isEmpty()) return false;
            StreamSniffer.StreamInfo top = ranked.streams.get(0);
            if (ranked.topEvidence == StreamSniffer.AudioEvidence.MISMATCH || ranked.languageFallback) return false;
            return top.seekable && (top.isVerified4K() || (warmHit && top.is4K()));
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
            StreamSniffer.StreamInfo top = ranked.streams.isEmpty() ? null : ranked.streams.get(0);
            String headline;
            if (overrideHeadline != null) {
                headline = overrideHeadline;
            } else if (top == null) {
                headline = identity.wantsSpecificLanguage()
                    ? ("Finding " + identity.requestedLanguage + " 4K stream…")
                    : "Finding verified 4K stream…";
            } else if (ranked.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED) {
                headline = "Ready: " + top.displayBadge(identity.requestedLanguage)
                    + ((!top.isVerified4K() || !top.seekable) && !running4KProviders.isEmpty() ? " · finding seekable 4K…" : "");
            } else {
                headline = "Found " + top.displayBadge("Original") + " · verifying audio…";
            }
            String detail = runningNames.isEmpty()
                ? (top != null ? "Launching 4K Native TV Player…" : "Checking free backends…")
                : ("Querying " + String.join(", ", runningNames));
            l.onProgress(new Progress(attemptId, headline, detail, ranked.streams.size(), top));
        }

        void finishNow() {
            if (done.get()) return;
            StreamSniffer.RankedResult ranked = snapshotRanked();
            if (!ranked.streams.isEmpty()) complete();
        }

        void complete() {
            if (!done.compareAndSet(false, true)) return;
            StreamSniffer.RankedResult ranked = snapshotRanked();
            List<StreamSniffer.SubtitleTrack> subs = new ArrayList<>(collectedSubs);
            long elapsed = System.currentTimeMillis() - startedAtMs;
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
                warmHit
            );
            if (!ranked.streams.isEmpty()) {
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
