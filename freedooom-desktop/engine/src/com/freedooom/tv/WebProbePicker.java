package com.freedooom.tv;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Desktop port of the v9 AutoStreamPicker: probes movie sites in silent off-screen browser windows (owned by the
 * Electron shell) using a sliding pool of 3, inspects their HLS/MP4 streams for resolution and audio languages,
 * and selects the highest-quality match, with the same timeouts (8.5 s per probe, 2.4 s grace after a find,
 * 1.8 s settle on an unbeatable 4K master, 38 s total cap) and the same ranking.
 */
final class WebProbePicker {
    private static final int MAX_PARALLEL = 3;
    private static final long PROBE_TIMEOUT_MS = 8500L;
    private static final long PROBE_POST_FOUND_GRACE_MS = 2400L;
    private static final long IDEAL_SETTLE_MS = 1800L;
    private static final long MAX_TOTAL_SCAN_MS = 38000L;
    private static final long POLL_INTERVAL_MS = 650L;
    private static final AtomicInteger PROBE_IDS = new AtomicInteger();

    interface Callback {
        void onPicked(List<StreamSniffer.StreamInfo> streams, List<StreamSniffer.SubtitleTrack> subs,
                      String resolvedOriginalLanguage, String audioFallbackNotice);
        void onFallback(String siteName, String siteUrl);
    }

    private final DesktopController main;
    private final String tmdbId;
    private final String movieTitle;
    private final String preferredLanguage;
    private final String originalLanguage;
    private final boolean scanAllSites;
    private final List<String> queue;
    private final int totalSites;
    private final Callback callback;
    private final ExecutorService inspectPool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "freedooom-inspect");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger pendingInspections = new AtomicInteger(0);

    private final List<Probe> activeProbes = new ArrayList<>();
    private final List<StreamSniffer.StreamInfo> foundStreams = new CopyOnWriteArrayList<>();
    private final List<StreamSniffer.SubtitleTrack> foundSubs = new CopyOnWriteArrayList<>();
    private final Set<String> fetchedUrls = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<String, String> pendingLangHints = new ConcurrentHashMap<>();
    private final Map<String, Integer> pendingHeightHints = new ConcurrentHashMap<>();
    private final Set<String> seenSubs = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private volatile boolean finished;
    private boolean idealSettleScheduled;
    private boolean singleSiteMode;
    private int completedSites;
    private String detectedOriginalLanguage = "";
    private String firstSiteName = "";
    private String firstSiteUrl = "";
    private long generation;

    WebProbePicker(DesktopController main, String tmdbId, String movieTitle, String preferredLanguage,
                   String originalLanguage, List<String> sites, boolean scanAllSites, Callback callback) {
        this.main = main;
        this.tmdbId = tmdbId;
        this.movieTitle = movieTitle;
        this.preferredLanguage = preferredLanguage != null && !preferredLanguage.isEmpty() ? preferredLanguage : "Original";
        String canonOrig = StreamSniffer.canonicalLanguage(originalLanguage);
        this.originalLanguage = canonOrig != null ? canonOrig : "";
        this.scanAllSites = scanAllSites;
        this.singleSiteMode = !scanAllSites;
        this.queue = new ArrayList<>(sites);
        this.totalSites = this.queue.size();
        this.callback = callback;
    }

    void start() {
        long gen = ++generation;
        main.showPickerOverlay(movieTitle, "Checking available sources…", "", "Esc to cancel");
        fillSlots();
        main.postDelayed(() -> poll(gen), 900L);
        main.postDelayed(() -> { if (gen == generation) onTotalTimeout(); }, MAX_TOTAL_SCAN_MS);
    }

    private void poll(long gen) {
        if (finished || gen != generation) return;
        long now = DesktopController.uptimeMillis();
        for (Probe probe : new ArrayList<>(activeProbes)) {
            if (probe.shouldRetire(now)) retireProbe(probe);
        }
        main.postDelayed(() -> poll(gen), POLL_INTERVAL_MS);
    }

    void cancel() {
        if (finished) return;
        finished = true;
        cleanup();
    }

    boolean isActive() {
        return !finished;
    }

    void playBestNow() {
        if (finished || foundStreams.isEmpty()) return;
        finishWithBest();
    }

    private boolean wantsSpecificLanguage() {
        return !"Original".equalsIgnoreCase(preferredLanguage);
    }

    private String effectiveOriginalLanguage() {
        return !originalLanguage.isEmpty() ? originalLanguage : detectedOriginalLanguage;
    }

    private void updateUi() {
        if (finished) return;
        String status;
        String langNote = wantsSpecificLanguage() ? " · " + preferredLanguage + " audio" : "";
        if (foundStreams.isEmpty()) {
            status = "Scanning sites for highest quality" + langNote + "…";
        } else {
            StreamSniffer.RankedResult ranked = StreamSniffer.rankStreams(
                foundStreams, preferredLanguage, effectiveOriginalLanguage());
            StreamSniffer.StreamInfo top = ranked.streams.get(0);
            if (wantsSpecificLanguage() && ranked.languageFallback) {
                status = "Best so far: " + top.displayBadge("Original") + " · checking sites for " + preferredLanguage + "…";
            } else if (!top.is4K() && scanAllSites && (!queue.isEmpty() || !activeProbes.isEmpty())) {
                status = "Best so far: " + top.displayBadge(preferredLanguage) + " · checking for higher quality…";
            } else {
                status = "Best so far: " + top.displayBadge(preferredLanguage);
            }
        }
        List<String> activeNames = new ArrayList<>();
        for (Probe p : activeProbes) activeNames.add(p.siteName);
        String checking = activeNames.isEmpty()
            ? (pendingInspections.get() > 0 ? "Inspecting streams…" : "Starting the player…")
            : "Checking " + String.join(", ", activeNames);
        String detail;
        if (scanAllSites && totalSites > 1) {
            detail = "Sites " + Math.min(completedSites + activeProbes.size(), totalSites)
                + "/" + totalSites + " · " + foundStreams.size() + " found · " + checking;
        } else {
            detail = checking;
        }
        String hint = foundStreams.isEmpty() ? "Esc to cancel" : "Enter to play best so far   ·   Esc to cancel";
        main.showPickerOverlay(movieTitle, status, detail, hint);
    }

    private void fillSlots() {
        if (finished) return;
        int limit = singleSiteMode ? 1 : MAX_PARALLEL;
        while (activeProbes.size() < limit && !queue.isEmpty()) {
            String site = queue.remove(0);
            String url = MovieSources.watchUrl(site, tmdbId, movieTitle);
            if (!MovieSources.allowed(url)) {
                completedSites++;
                continue;
            }
            if (firstSiteUrl.isEmpty()) {
                firstSiteName = site;
                firstSiteUrl = url;
            }
            Probe probe = new Probe(site, url);
            activeProbes.add(probe);
            DesktopMain.log("Probing " + site + " (" + (completedSites + activeProbes.size()) + "/" + totalSites + ") tmdb=" + tmdbId);
            probe.start();
        }
        updateUi();
        maybeComplete();
    }

    private void retireProbe(Probe probe) {
        if (finished || !activeProbes.remove(probe)) return;
        probe.destroy();
        completedSites++;
        if (singleSiteMode) {
            if (!foundStreams.isEmpty()) {
                if (pendingInspections.get() == 0) finishWithBest();
                else updateUi();
                return;
            }
            // Chosen site produced nothing: fall back to scanning remaining sites
            singleSiteMode = false;
        }
        fillSlots();
    }

    private void maybeComplete() {
        if (finished) return;
        if (singleSiteMode && activeProbes.isEmpty() && pendingInspections.get() == 0) {
            if (!foundStreams.isEmpty()) finishWithBest();
            else {
                singleSiteMode = false;
                fillSlots();
            }
            return;
        }
        if (activeProbes.isEmpty() && queue.isEmpty() && pendingInspections.get() == 0) {
            if (!foundStreams.isEmpty()) finishWithBest();
            else finishWithFallback();
        }
    }

    private void onTotalTimeout() {
        if (finished) return;
        DesktopMain.log("Scan cap reached with " + foundStreams.size() + " streams across " + completedSites + " sites");
        if (!foundStreams.isEmpty()) finishWithBest();
        else finishWithFallback();
    }

    private boolean isUnbeatable(StreamSniffer.StreamInfo info) {
        if (info == null || !info.is4K() || !info.masterPlaylist) return false;
        if (wantsSpecificLanguage()) return info.hasAudioLanguage(preferredLanguage);
        String orig = effectiveOriginalLanguage();
        if (info.isWrongDub(orig)) return false;
        return orig.isEmpty() || info.hasAudioLanguage(orig);
    }

    private void mergeLateHints(String mediaUrl, String langHint, int heightHint) {
        if (mediaUrl == null || mediaUrl.isEmpty()) return;
        if (langHint != null && !langHint.isEmpty()) {
            pendingLangHints.merge(mediaUrl, langHint, (a, b) -> a.contains(b) ? a : (a + " " + b));
        }
        if (heightHint > 0) pendingHeightHints.merge(mediaUrl, heightHint, Math::max);
        for (int i = 0; i < foundStreams.size(); i++) {
            StreamSniffer.StreamInfo existing = foundStreams.get(i);
            if (existing.url.equals(mediaUrl)) {
                StreamSniffer.StreamInfo updated = existing.withHints(langHint, heightHint);
                if (updated != existing) {
                    foundStreams.set(i, updated);
                    updateUi();
                }
                return;
            }
        }
    }

    private void onCandidateInspected(Probe sourceProbe, StreamSniffer.StreamInfo info) {
        if (finished || info == null) return;
        String lateLang = pendingLangHints.get(info.url);
        Integer lateHeight = pendingHeightHints.get(info.url);
        if ((lateLang != null && !lateLang.isEmpty()) || (lateHeight != null && lateHeight > 0)) {
            info = info.withHints(lateLang, lateHeight != null ? lateHeight : 0);
        }
        boolean replaced = false;
        for (int i = 0; i < foundStreams.size(); i++) {
            StreamSniffer.StreamInfo existing = foundStreams.get(i);
            if (existing.url.equals(info.url)) {
                foundStreams.set(i, existing.merge(info));
                replaced = true;
                break;
            }
        }
        if (!replaced) foundStreams.add(info);
        if (sourceProbe != null) sourceProbe.markFound();

        StreamSniffer.RankedResult ranked = StreamSniffer.rankStreams(
            foundStreams, preferredLanguage, effectiveOriginalLanguage());
        StreamSniffer.StreamInfo top = ranked.streams.get(0);
        DesktopMain.log("Candidate " + info.displayBadge(preferredLanguage)
            + " (effH=" + info.effectiveHeight() + ", langs=" + info.audioLanguages
            + ", host=" + StreamBackend.safeHost(info.url) + ")");
        updateUi();

        if (!idealSettleScheduled && isUnbeatable(top)) {
            idealSettleScheduled = true;
            DesktopMain.log("Unbeatable stream found: " + top.displayBadge(preferredLanguage) + " — settling in " + IDEAL_SETTLE_MS + "ms");
            long gen = generation;
            main.postDelayed(() -> { if (gen == generation) finishWithBest(); }, IDEAL_SETTLE_MS);
        }
    }

    private void finishWithBest() {
        if (finished) return;
        String effOrig = effectiveOriginalLanguage();
        StreamSniffer.RankedResult ranked = StreamSniffer.rankStreams(foundStreams, preferredLanguage, effOrig);
        if (ranked.streams.isEmpty()) {
            finishWithFallback();
            return;
        }
        finished = true;
        List<StreamSniffer.StreamInfo> finalStreams = ranked.streams;
        List<StreamSniffer.SubtitleTrack> finalSubs = new ArrayList<>(foundSubs);
        StreamSniffer.StreamInfo winner = finalStreams.get(0);
        String notice = null;
        if (ranked.languageFallback) {
            if (ranked.topEvidence == StreamSniffer.AudioEvidence.UNVERIFIED) {
                notice = preferredLanguage + " audio not available · Audio unverified (" + winner.qualityLabel() + ")";
            } else {
                String actual = !winner.audioLanguages.isEmpty() ? winner.audioLanguages.get(0) : "alternate";
                notice = preferredLanguage + " audio not available · Playing " + actual + " (" + winner.qualityLabel() + ")";
            }
        }
        DesktopMain.log("Picked winner: " + winner.displayBadge(preferredLanguage)
            + " (fallback=" + ranked.languageFallback + ", evidence=" + ranked.topEvidence + ", origLang=" + effOrig + ")"
            + " out of " + finalStreams.size() + " streams across " + completedSites + " checked sites");
        cleanup();
        callback.onPicked(finalStreams, finalSubs, effOrig, notice);
    }

    private void finishWithFallback() {
        if (finished) return;
        finished = true;
        DesktopMain.log("No native stream found across sites; falling back: " + firstSiteName);
        cleanup();
        callback.onFallback(firstSiteName, firstSiteUrl);
    }

    private void cleanup() {
        generation++;
        for (Probe probe : activeProbes) probe.destroy();
        activeProbes.clear();
        inspectPool.shutdownNow();
        main.hidePickerOverlay();
    }

    private Probe probe(int id) {
        for (Probe p : activeProbes) if (p.id == id) return p;
        return null;
    }

    // ------------------------------------------------------------------------------------------------ shell callbacks

    void onRequests(int probeId, String ua, List<Object> items) {
        Probe probe = probe(probeId);
        if (finished || probe == null) return;
        if (ua != null && !ua.isEmpty()) probe.userAgent = ua;
        for (Object o : items) {
            Map<String, Object> item = MiniJson.asObject(o);
            if (item == null) continue;
            String reqUrl = MiniJson.str(item, "url");
            if (StreamSniffer.isSubtitleCandidate(reqUrl) && seenSubs.add(reqUrl)) {
                StreamSniffer.SubtitleTrack sub = StreamSniffer.parseSubtitleUrl(reqUrl);
                if (sub != null) foundSubs.add(sub);
            } else if (StreamSniffer.isStreamCandidate(reqUrl) && fetchedUrls.add(reqUrl)) {
                String cookie = MiniJson.str(item, "cookie");
                Map<String, String> headers = StreamSniffer.normalizeHeaders(
                    DesktopController.stringMap(item.get("headers")), probe.originReferer, probe.userAgent,
                    cookie.isEmpty() ? null : cookie);
                DesktopMain.log(probe.siteName + " intercepted " + StreamBackend.safeHost(reqUrl));
                probe.inspectAsync(reqUrl, headers, StreamSniffer.isHls(reqUrl), null, "", 0);
            }
        }
    }

    void onDrain(int probeId, String raw) {
        Probe probe = probe(probeId);
        if (finished || probe == null || probe.failed || raw == null || raw.length() < 4) return;
        List<Object> items = MiniJson.asArray(DesktopController.safeParse(raw));
        if (items == null) return;
        for (Object o : items) {
            Map<String, Object> item = MiniJson.asObject(o);
            if (item == null) continue;
            String kind = MiniJson.str(item, "kind");
            if ("meta".equals(kind)) {
                String canon = StreamSniffer.canonicalLanguage(MiniJson.str(item, "origLang"));
                if (canon != null && detectedOriginalLanguage.isEmpty()) {
                    detectedOriginalLanguage = canon;
                    DesktopMain.log(probe.siteName + " reported original language: " + canon);
                }
                continue;
            }
            String mediaUrl = MiniJson.str(item, "url");
            boolean hls = MiniJson.bool(item, "hls", false);
            String ref = item.containsKey("referer") ? MiniJson.str(item, "referer") : probe.originReferer;
            String playlist = MiniJson.str(item, "playlist");
            String langHint = MiniJson.str(item, "langHint");
            int heightHint = MiniJson.numInt(item, "heightHint", 0);
            if ("sub".equals(kind)) {
                if (StreamSniffer.isSubtitleCandidate(mediaUrl) && seenSubs.add(mediaUrl)) {
                    StreamSniffer.SubtitleTrack sub = StreamSniffer.parseSubtitleUrl(mediaUrl);
                    String subLang = MiniJson.str(item, "subLang");
                    String subLabel = MiniJson.str(item, "subLabel");
                    if (sub != null) {
                        if (!subLabel.isEmpty() || !subLang.isEmpty()) {
                            String code = !subLang.isEmpty() ? subLang : sub.language;
                            String lbl = !subLabel.isEmpty() ? subLabel : sub.label;
                            sub = new StreamSniffer.SubtitleTrack(sub.url, code, lbl, sub.mimeType);
                        }
                        foundSubs.add(sub);
                    }
                }
            } else if (!StreamSniffer.isNoiseUrl(mediaUrl)) {
                if (fetchedUrls.add(mediaUrl)) {
                    String cookie = main.webCookies.get(mediaUrl);
                    Map<String, String> headers = StreamSniffer.normalizeHeaders(
                        null, ref.isEmpty() ? probe.originReferer : ref, probe.userAgent, cookie);
                    DesktopMain.log(probe.siteName + " JS-drained (hls=" + hls + ", body=" + playlist.length()
                        + ", lang=" + langHint + ", h=" + heightHint + ") " + StreamBackend.safeHost(mediaUrl));
                    probe.inspectAsync(mediaUrl, headers, hls || StreamSniffer.isHls(mediaUrl), playlist, langHint, heightHint);
                } else if ((langHint != null && !langHint.isEmpty()) || heightHint > 0) {
                    // Separate fetch dedup from evidence merging so late audio/quality hints are never lost
                    mergeLateHints(mediaUrl, langHint, heightHint);
                }
            }
        }
    }

    void onMainFrameError(int probeId, int status) {
        Probe probe = probe(probeId);
        if (finished || probe == null) return;
        DesktopMain.log(probe.siteName + (status >= 400 ? " HTTP " + status : " main-frame error"));
        probe.failed = true;
        main.post(() -> retireProbe(probe));
    }

    private final class Probe {
        final int id = PROBE_IDS.incrementAndGet();
        final String siteName;
        final String pageUrl;
        final String host;
        final String originReferer;
        final long startedAtMs;
        long firstFoundAtMs;
        String userAgent = "";
        boolean failed;
        boolean open;

        Probe(String siteName, String pageUrl) {
            this.siteName = siteName;
            this.pageUrl = pageUrl;
            String h = "";
            try {
                String parsed = new URI(pageUrl).getHost();
                if (parsed != null) h = parsed;
            } catch (Exception ignored) {}
            this.host = h;
            this.originReferer = "https://" + this.host + "/";
            this.startedAtMs = DesktopController.uptimeMillis();
        }

        void markFound() {
            if (firstFoundAtMs == 0L) firstFoundAtMs = DesktopController.uptimeMillis();
        }

        boolean shouldRetire(long nowMs) {
            if (failed) return true;
            if (firstFoundAtMs > 0L && nowMs - firstFoundAtMs >= PROBE_POST_FOUND_GRACE_MS) return true;
            return nowMs - startedAtMs >= PROBE_TIMEOUT_MS;
        }

        void start() {
            open = true;
            DesktopMain.emit(DesktopMain.event("probe", "action", "open", "id", id, "url", pageUrl, "host", host,
                "poll", POLL_INTERVAL_MS));
        }

        void inspectAsync(String reqUrl, Map<String, String> headers, boolean forceHls,
                          String inlinePlaylist, String langHint, int heightHint) {
            if (finished) return;
            if (inlinePlaylist != null && inlinePlaylist.contains("#EXTM3U")) {
                StreamSniffer.StreamInfo parsed = StreamSniffer.parsePlaylist(reqUrl, headers, inlinePlaylist);
                if (parsed != null) {
                    StreamSniffer.StreamInfo tagged = parsed.withHints(langHint, heightHint).withSite(siteName, pageUrl);
                    main.post(() -> onCandidateInspected(Probe.this, tagged));
                    return;
                }
            }
            pendingInspections.incrementAndGet();
            try {
                inspectPool.execute(() -> {
                    StreamSniffer.StreamInfo info = null;
                    try {
                        if (!finished) info = StreamSniffer.inspect(reqUrl, headers, forceHls);
                    } finally {
                        StreamSniffer.StreamInfo finalInfo = info;
                        main.post(() -> {
                            pendingInspections.decrementAndGet();
                            if (finalInfo != null && !finished) {
                                StreamSniffer.StreamInfo tagged = finalInfo.withHints(langHint, heightHint)
                                    .withSite(siteName, pageUrl);
                                onCandidateInspected(Probe.this, tagged);
                            } else if (!finished) {
                                DesktopMain.log(siteName + " inspect rejected " + StreamBackend.safeHost(reqUrl));
                                maybeComplete();
                            }
                        });
                    }
                });
            } catch (Exception ignored) {
                pendingInspections.decrementAndGet();
            }
        }

        void destroy() {
            if (open) {
                open = false;
                DesktopMain.emit(DesktopMain.event("probe", "action", "close", "id", id));
            }
        }
    }
}
