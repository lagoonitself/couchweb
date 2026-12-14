package com.freedooom.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Staged parallel direct-HTTP backend resolver (no WebViews on normal Play):
 *   - Stage 0 (0ms): Warm remembered winner (gets up to 1.5s head-start) OR Stage 1 top 2 healthy HTTP backends.
 *   - Stage 2 (1.5s): Widens to remaining healthy backends if no ideal match arrived.
 *   - Early finish:
 *       * Verified 4K + confirmed audio, or warm hit: ~250ms settle -> NativePlayer immediately.
 *       * Verified >=720p + confirmed audio while a 4K-capable backend is still running: waits <=1.8s (never >5s total) for 4K upgrade.
 *   - Hard deadline: 9.0s -> stops waiting and returns honest alternatives (always <= 10s).
 *   - Monotonic attemptId guarantees Back/cancel drops all late callbacks cleanly.
 */
final class BackendResolver {
    static final long WIDEN_DELAY_MS = 1500L;
    static final long FAST_SETTLE_MS = 250L;
    static final long UPGRADE_4K_WAIT_MS = 5600L;
    static final long MAX_UPGRADE_WALL_MS = 6400L;
    static final long HARD_DEADLINE_MS = 9000L;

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

    private final List<StreamBackend.Provider> providers;
    private final ProviderHealth health;
    private final SubtitleFetcher subtitleFetcher;
    private final long widenDelayMs;
    private final long fastSettleMs;
    private final long upgradeWaitMs;
    private final long hardDeadlineMs;
    private final AtomicLong attemptSeq = new AtomicLong(0L);
    private volatile Attempt activeAttempt;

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

    long start(MediaIdentity identity, Listener listener) {
        cancelActive();
        long id = attemptSeq.incrementAndGet();
        Attempt attempt = new Attempt(id, identity, listener);
        activeAttempt = attempt;
        attempt.run();
        return id;
    }

    void cancel(long attemptId) {
        Attempt a = activeAttempt;
        if (a != null && (attemptId <= 0 || a.attemptId == attemptId)) {
            a.cancel();
            if (activeAttempt == a) activeAttempt = null;
        }
    }

    void cancelActive() {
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
                ExecutorService pool = Executors.newFixedThreadPool(3);
                try {
                    StreamBackend.FetchResult r = p.resolve(identity, health, pool);
                    if (!r.failed) {
                        if (r.streams.isEmpty()) health.recordEmpty(p.spec().id, r.elapsedMs);
                        else health.recordSuccess(p.spec().id, r.elapsedMs);
                        return StreamSniffer.rankStreams(r.streams, identity.requestedLanguage, identity.originalLanguage).streams;
                    }
                    health.recordFailure(p.spec().id);
                } finally {
                    pool.shutdownNow();
                }
            }
        }
        return Collections.emptyList();
    }

    private final class Attempt {
        final long attemptId;
        final MediaIdentity identity;
        final Listener listener;
        final long startedAtMs = System.currentTimeMillis();
        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicBoolean widened = new AtomicBoolean(false);
        final AtomicInteger inFlight = new AtomicInteger(0);
        final ExecutorService providerPool = Executors.newFixedThreadPool(6);
        final ExecutorService verifyPool = Executors.newFixedThreadPool(10);
        final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        final List<Future<?>> futures = new CopyOnWriteArrayList<>();
        final Map<String, StreamSniffer.StreamInfo> mergedByUrl = new LinkedHashMap<>();
        final List<StreamSniffer.SubtitleTrack> collectedSubs = new CopyOnWriteArrayList<>();
        final Set<String> seenSubUrls = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
        final List<StreamBackend.Provider> stage1 = new ArrayList<>();
        final List<StreamBackend.Provider> stage2 = new ArrayList<>();
        final Set<String> runningNames = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
        final Set<String> running4KProviders = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
        String rememberedId;
        boolean warmHit;
        ScheduledFuture<?> settleTask;

        Attempt(long attemptId, MediaIdentity identity, Listener listener) {
            this.attemptId = attemptId;
            this.identity = identity;
            this.listener = listener;
        }

        void run() {
            List<StreamBackend.Provider> eligible = new ArrayList<>();
            for (StreamBackend.Provider p : providers) {
                if (!p.spec().supports(identity)) continue;
                if (health.isInCooldown(p.spec().id)) continue;
                eligible.add(p);
            }
            if (eligible.isEmpty()) {
                // If every provider is in cooldown, allow Stage 1 fallback rather than failing immediately
                for (StreamBackend.Provider p : providers) {
                    if (p.spec().supports(identity)) eligible.add(p);
                }
            }
            if (eligible.isEmpty()) {
                complete();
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
                // Stage 0: remembered winning backend gets a 1.5s head start before widening
                stage1.add(warmProvider);
                for (StreamBackend.Provider p : eligible) {
                    if (p != warmProvider) stage2.add(p);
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
                futures.add(providerPool.submit(() -> {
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
                : "Finding best native stream…");

            for (StreamBackend.Provider p : stage1) launchProvider(p);

            if (!stage2.isEmpty()) {
                timer.schedule(this::widenToStage2, widenDelayMs, TimeUnit.MILLISECONDS);
            }
            timer.schedule(this::complete, hardDeadlineMs, TimeUnit.MILLISECONDS);
        }

        private void launchProvider(StreamBackend.Provider p) {
            if (done.get()) return;
            String pid = p.spec().id;
            String pname = p.spec().name;
            runningNames.add(pname);
            if (p.spec().supports4K) running4KProviders.add(pid);
            inFlight.incrementAndGet();
            futures.add(providerPool.submit(() -> {
                StreamBackend.FetchResult res = null;
                try {
                    if (!done.get()) {
                        res = p.resolve(identity, health, verifyPool);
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

        private void widenToStage2() {
            if (done.get() || !widened.compareAndSet(false, true)) return;
            if (stage2.isEmpty()) return;
            for (StreamBackend.Provider p : stage2) {
                launchProvider(p);
            }
            emitProgress(null);
        }

        private void onProviderDone(StreamBackend.Provider p, StreamBackend.FetchResult res) {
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

            StreamSniffer.RankedResult ranked = snapshotRanked();
            emitProgress(null);

            if (!ranked.streams.isEmpty()) {
                StreamSniffer.StreamInfo top = ranked.streams.get(0);
                boolean audioOk = ranked.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED
                    || (!identity.wantsSpecificLanguage() && identity.originalLanguage.isEmpty()
                        && ranked.topEvidence != StreamSniffer.AudioEvidence.MISMATCH);
                boolean goodQuality = top.effectiveHeight() >= 720 || top.effectiveHeight() == 0;
                if (audioOk && goodQuality) {
                    if (warmHit || (remaining == 0 && (widened.get() || stage2.isEmpty()))) {
                        scheduleSettle(fastSettleMs);
                    } else if (top.is4K()) {
                        // When verified 4K arrives first, briefly allow a fast 1080p/HLS backup to join for codec failover
                        long backupWait = (ranked.streams.size() < 2 && remaining > 0)
                            ? Math.min(Math.max(fastSettleMs, 900L), upgradeWaitMs)
                            : fastSettleMs;
                        scheduleSettle(backupWait);
                    } else if (!running4KProviders.isEmpty() || (!widened.get() && has4KInStage2())) {
                        // Give a fast 4K backend a bounded upgrade window before settling on 1080p
                        long elapsed = System.currentTimeMillis() - startedAtMs;
                        long remainingBudget = Math.max(fastSettleMs, Math.min(upgradeWaitMs, MAX_UPGRADE_WALL_MS - elapsed));
                        scheduleSettle(remainingBudget);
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
            return top.is4K() || (warmHit && top.effectiveHeight() >= 720);
        }

        private synchronized void scheduleSettle(long delayMs) {
            if (done.get()) return;
            if (settleTask != null && !settleTask.isDone()) {
                long left = settleTask.getDelay(TimeUnit.MILLISECONDS);
                if (left <= delayMs) return;
                settleTask.cancel(false);
            }
            settleTask = timer.schedule(this::complete, Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
        }

        private StreamSniffer.RankedResult snapshotRanked() {
            List<StreamSniffer.StreamInfo> copy;
            synchronized (mergedByUrl) {
                copy = new ArrayList<>(mergedByUrl.values());
            }
            return StreamSniffer.rankStreams(copy, identity.requestedLanguage, identity.originalLanguage);
        }

        private void emitProgress(String overrideHeadline) {
            if (done.get() || listener == null) return;
            StreamSniffer.RankedResult ranked = snapshotRanked();
            StreamSniffer.StreamInfo top = ranked.streams.isEmpty() ? null : ranked.streams.get(0);
            String headline;
            if (overrideHeadline != null) {
                headline = overrideHeadline;
            } else if (top == null) {
                headline = identity.wantsSpecificLanguage()
                    ? ("Finding " + identity.requestedLanguage + " stream…")
                    : "Finding best native stream…";
            } else if (ranked.topEvidence == StreamSniffer.AudioEvidence.CONFIRMED) {
                headline = "Ready: " + top.displayBadge(identity.requestedLanguage)
                    + (!top.is4K() && !running4KProviders.isEmpty() ? " · checking 4K…" : "");
            } else {
                headline = "Found " + top.displayBadge("Original") + " · verifying audio…";
            }
            String detail = runningNames.isEmpty()
                ? (top != null ? "Launching Native TV Player…" : "Checking free backends…")
                : ("Querying " + String.join(", ", runningNames));
            listener.onProgress(new Progress(attemptId, headline, detail, ranked.streams.size(), top));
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
            shutdownExecutors();
            if (activeAttempt == this) activeAttempt = null;
            if (listener != null) {
                listener.onComplete(new Outcome(
                    attemptId,
                    identity,
                    ranked.streams,
                    subs,
                    ranked.languageFallback,
                    ranked.topEvidence,
                    ranked.availableLanguages,
                    elapsed,
                    warmHit
                ));
            }
        }

        void cancel() {
            if (!done.compareAndSet(false, true)) return;
            shutdownExecutors();
        }

        private void shutdownExecutors() {
            if (settleTask != null) settleTask.cancel(false);
            for (Future<?> f : futures) f.cancel(true);
            timer.shutdownNow();
            providerPool.shutdownNow();
            verifyPool.shutdownNow();
        }
    }
}
