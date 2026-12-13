package com.freedooom.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Probes multiple movie sites in parallel in silent off-screen WebViews, inspects their HLS/MP4
 * playlists for resolution and preferred audio language, and picks the highest-scoring live stream.
 */
final class AutoStreamPicker {
    private static final String TAG = "FreedooomPicker";
    private static final int MAX_PARALLEL = 2;
    private static final long WAVE_TIMEOUT_MS = 15000L;
    private static final long SETTLE_AFTER_FIRST_MS = 3200L;
    private static final long SETTLE_AFTER_IDEAL_MS = 1200L;
    private static final long POLL_INTERVAL_MS = 650L;

    // Ensures silent background probing without any audio bleed on TV speakers.
    private static final String SILENT_PROBE_JS =
        "(() => { try {" +
        "  const origPlay = HTMLMediaElement.prototype.play;" +
        "  HTMLMediaElement.prototype.play = function() { try { this.muted = true; this.volume = 0; } catch {} return origPlay.apply(this, arguments); };" +
        "  new MutationObserver(() => { try { document.querySelectorAll('video,audio').forEach(m => { m.muted = true; m.volume = 0; }); } catch {} }).observe(document.documentElement || document, { childList: true, subtree: true });" +
        "} catch {} })();";

    interface Callback {
        void onPicked(List<StreamSniffer.StreamInfo> streams, List<StreamSniffer.SubtitleTrack> subs);
        void onFallback(String siteName, String siteUrl);
    }

    private final Context context;
    private final FrameLayout root;
    private final String remoteScript;
    private final String tmdbId;
    private final String movieTitle;
    private final String preferredLanguage;
    private final List<String> queue;
    private final Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService inspectPool = Executors.newFixedThreadPool(4);

    private final List<Probe> activeProbes = new ArrayList<>();
    private final List<StreamSniffer.StreamInfo> foundStreams = new CopyOnWriteArrayList<>();
    private final List<StreamSniffer.SubtitleTrack> foundSubs = new CopyOnWriteArrayList<>();
    private final Set<String> triedUrls = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<String> seenSubs = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private FrameLayout overlay;
    private TextView statusView;
    private TextView detailView;
    private boolean finished;
    private boolean settleScheduled;
    private int waveIndex;
    private String firstSiteName = "";
    private String firstSiteUrl = "";

    private final Runnable waveTimeout = this::onWaveTimeout;
    private final Runnable settleRunnable = this::finishWithBest;
    private final Runnable pollRunnable = new Runnable() {
        @Override public void run() {
            if (finished) return;
            for (Probe probe : new ArrayList<>(activeProbes)) {
                probe.poll();
            }
            main.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    AutoStreamPicker(Context context, FrameLayout root, String remoteScript,
                     String tmdbId, String movieTitle, String preferredLanguage,
                     List<String> sites, Callback callback) {
        this.context = context;
        this.root = root;
        this.remoteScript = remoteScript;
        this.tmdbId = tmdbId;
        this.movieTitle = movieTitle;
        this.preferredLanguage = preferredLanguage != null ? preferredLanguage : "Original";
        this.queue = new ArrayList<>(sites);
        this.callback = callback;
    }

    void start() {
        buildOverlay();
        launchNextWave();
        main.postDelayed(pollRunnable, 900L);
    }

    void cancel() {
        if (finished) return;
        finished = true;
        cleanup();
    }

    boolean isActive() {
        return !finished;
    }

    private void buildOverlay() {
        overlay = new FrameLayout(context);
        overlay.setBackgroundColor(0xff090e14);
        overlay.setClickable(true);
        overlay.setFocusable(true);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(36);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(context);
        title.setText(movieTitle != null && !movieTitle.isEmpty() ? movieTitle : "Finding stream");
        title.setTextColor(0xffffffff);
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        box.addView(title);

        ProgressBar spinner = new ProgressBar(context);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(0xff81f5c7));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(48), dp(48));
        sp.topMargin = dp(24);
        sp.bottomMargin = dp(20);
        box.addView(spinner, sp);

        statusView = new TextView(context);
        statusView.setText("Finding highest quality stream…");
        statusView.setTextColor(0xff81f5c7);
        statusView.setTextSize(19);
        statusView.setGravity(Gravity.CENTER);
        box.addView(statusView);

        detailView = new TextView(context);
        detailView.setTextColor(0xffabb5c1);
        detailView.setTextSize(15);
        detailView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(-2, -2);
        dpLp.topMargin = dp(10);
        box.addView(detailView, dpLp);

        TextView hint = new TextView(context);
        hint.setText("Press Back to cancel");
        hint.setTextColor(0xff6b7785);
        hint.setTextSize(13);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-2, -2);
        hp.topMargin = dp(28);
        box.addView(hint, hp);

        overlay.addView(box, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        overlay.requestFocus();
    }

    private void launchNextWave() {
        if (finished) return;
        destroyActiveProbes();
        main.removeCallbacks(waveTimeout);

        List<String> batch = new ArrayList<>();
        while (batch.size() < MAX_PARALLEL && !queue.isEmpty()) {
            String site = queue.remove(0);
            String url = MovieSources.watchUrl(site, tmdbId, movieTitle);
            if (!MovieSources.allowed(url)) continue;
            if (firstSiteUrl.isEmpty()) {
                firstSiteName = site;
                firstSiteUrl = url;
            }
            batch.add(site);
            Probe probe = new Probe(site, url);
            activeProbes.add(probe);
            probe.start();
        }

        if (batch.isEmpty()) {
            if (!foundStreams.isEmpty()) {
                finishWithBest();
            } else {
                finishWithFallback();
            }
            return;
        }

        waveIndex++;
        String langNote = !"Original".equalsIgnoreCase(preferredLanguage) ? " · Prefer " + preferredLanguage : "";
        if (statusView != null) {
            statusView.setText(foundStreams.isEmpty()
                ? "Finding highest quality stream" + langNote + "…"
                : "Found " + bestStream().displayBadge(preferredLanguage) + " · checking for higher quality…");
        }
        if (detailView != null) {
            detailView.setText("Checking " + String.join(", ", batch));
        }
        if (overlay != null) overlay.bringToFront();
        Log.i(TAG, "Wave " + waveIndex + ": probing " + batch + " for tmdb=" + tmdbId);
        main.postDelayed(waveTimeout, WAVE_TIMEOUT_MS);
    }

    private void onWaveTimeout() {
        if (finished) return;
        if (!foundStreams.isEmpty()) {
            finishWithBest();
            return;
        }
        if (waveIndex < 2 && !queue.isEmpty()) {
            launchNextWave();
        } else {
            finishWithFallback();
        }
    }

    private StreamSniffer.StreamInfo bestStream() {
        List<StreamSniffer.StreamInfo> copy = new ArrayList<>(foundStreams);
        copy.sort((a, b) -> Integer.compare(b.score(preferredLanguage), a.score(preferredLanguage)));
        return copy.get(0);
    }

    private boolean isIdeal(StreamSniffer.StreamInfo info) {
        boolean wantsLang = preferredLanguage != null && !preferredLanguage.isEmpty()
            && !"Original".equalsIgnoreCase(preferredLanguage);
        if (wantsLang) {
            return info.hasAudioLanguage(preferredLanguage) && info.maxHeight >= 1000;
        }
        return info.is4K() && info.masterPlaylist;
    }

    private void onCandidateInspected(StreamSniffer.StreamInfo info) {
        if (finished || info == null) return;
        for (StreamSniffer.StreamInfo existing : foundStreams) {
            if (existing.url.equals(info.url)) return;
        }
        foundStreams.add(info);
        StreamSniffer.StreamInfo top = bestStream();
        Log.i(TAG, "Candidate " + info.displayBadge(preferredLanguage) + " (score=" + info.score(preferredLanguage) + ") " + info.url);

        if (statusView != null) {
            statusView.setText("Best so far: " + top.displayBadge(preferredLanguage));
        }
        if (detailView != null) {
            detailView.setText(foundStreams.size() + (foundStreams.size() == 1 ? " stream found" : " streams compared")
                + " · launching Native TV Player…");
        }

        if (isIdeal(top)) {
            main.removeCallbacks(settleRunnable);
            main.postDelayed(settleRunnable, SETTLE_AFTER_IDEAL_MS);
            settleScheduled = true;
        } else if (!settleScheduled) {
            settleScheduled = true;
            main.postDelayed(settleRunnable, SETTLE_AFTER_FIRST_MS);
        }
    }

    private void finishWithBest() {
        if (finished) return;
        if (foundStreams.isEmpty()) {
            finishWithFallback();
            return;
        }
        finished = true;
        List<StreamSniffer.StreamInfo> ranked = new ArrayList<>(foundStreams);
        ranked.sort((a, b) -> Integer.compare(b.score(preferredLanguage), a.score(preferredLanguage)));
        // Deduplicate by URL while preserving highest-ranked order
        Map<String, StreamSniffer.StreamInfo> dedup = new LinkedHashMap<>();
        for (StreamSniffer.StreamInfo s : ranked) {
            if (!dedup.containsKey(s.url)) dedup.put(s.url, s);
        }
        List<StreamSniffer.StreamInfo> finalStreams = new ArrayList<>(dedup.values());
        List<StreamSniffer.SubtitleTrack> finalSubs = new ArrayList<>(foundSubs);
        Log.i(TAG, "Picked winner: " + finalStreams.get(0).displayBadge(preferredLanguage)
            + " out of " + finalStreams.size() + " streams, " + finalSubs.size() + " subtitles");
        cleanup();
        callback.onPicked(finalStreams, finalSubs);
    }

    private void finishWithFallback() {
        if (finished) return;
        finished = true;
        Log.i(TAG, "No native stream found; falling back to website player: " + firstSiteName);
        cleanup();
        callback.onFallback(firstSiteName, firstSiteUrl);
    }

    private void destroyActiveProbes() {
        for (Probe probe : activeProbes) {
            probe.destroy();
        }
        activeProbes.clear();
    }

    private void cleanup() {
        main.removeCallbacks(waveTimeout);
        main.removeCallbacks(settleRunnable);
        main.removeCallbacks(pollRunnable);
        destroyActiveProbes();
        inspectPool.shutdownNow();
        if (overlay != null) {
            root.removeView(overlay);
            overlay = null;
        }
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    private final class Probe {
        final String siteName;
        final String pageUrl;
        final String host;
        final String originReferer;
        WebView view;
        String userAgent = "";
        boolean failed;

        Probe(String siteName, String pageUrl) {
            this.siteName = siteName;
            this.pageUrl = pageUrl;
            Uri parsed = Uri.parse(pageUrl);
            this.host = parsed.getHost() != null ? parsed.getHost() : "";
            this.originReferer = "https://" + this.host + "/";
        }

        void start() {
            WebView w = new WebView(context);
            this.view = w;
            // Must remain VISIBLE behind the opaque loading overlay so Chromium runs JS/RAF/hls.js at full speed.
            w.setVisibility(View.VISIBLE);
            w.setFocusable(false);
            w.setFocusableInTouchMode(false);
            w.getSettings().setJavaScriptEnabled(true);
            w.getSettings().setDomStorageEnabled(true);
            w.getSettings().setAllowFileAccess(false);
            w.getSettings().setAllowContentAccess(false);
            w.getSettings().setMediaPlaybackRequiresUserGesture(false);
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
            this.userAgent = w.getSettings().getUserAgentString();

            boolean early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
            if (early) {
                WebViewCompat.addDocumentStartJavaScript(w, SILENT_PROBE_JS + "\n" + remoteScript, Collections.singleton("*"));
            }
            w.setWebViewClient(new WebViewClient() {
                @Override public void onPageFinished(WebView v, String url) {
                    if (finished || view != v) return;
                    Log.i(TAG, siteName + " loaded " + url);
                    if (!early) {
                        v.evaluateJavascript(SILENT_PROBE_JS + "\n" + remoteScript, null);
                    }
                    v.evaluateJavascript("window.freedooomAutoStart && window.freedooomAutoStart()", null);
                }

                @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    if (!r.isForMainFrame()) return false;
                    Uri link = r.getUrl();
                    return !"https".equals(link.getScheme()) || !host.equals(link.getHost());
                }

                @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                    if (finished || view != v) return null;
                    String reqUrl = r.getUrl().toString();
                    if (StreamSniffer.isSubtitleCandidate(reqUrl) && seenSubs.add(reqUrl)) {
                        StreamSniffer.SubtitleTrack sub = StreamSniffer.parseSubtitleUrl(reqUrl);
                        if (sub != null) foundSubs.add(sub);
                    } else if (StreamSniffer.isStreamCandidate(reqUrl) && triedUrls.add(reqUrl)) {
                        String cookie = CookieManager.getInstance().getCookie(reqUrl);
                        Map<String, String> headers = StreamSniffer.normalizeHeaders(
                            r.getRequestHeaders(), originReferer, userAgent, cookie);
                        Log.i(TAG, siteName + " intercepted " + reqUrl);
                        inspectAsync(reqUrl, headers, StreamSniffer.isHls(reqUrl), null);
                    }
                    return null;
                }

                @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                    if (r.isForMainFrame()) {
                        Log.w(TAG, siteName + " main-frame error: " + e.getDescription());
                        failed = true;
                    }
                }

                @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse resp) {
                    if (r.isForMainFrame() && resp.getStatusCode() >= 400) {
                        Log.w(TAG, siteName + " HTTP " + resp.getStatusCode());
                        failed = true;
                    }
                }
            });

            // Insert behind opaque overlay at full viewport size so players initialize normally without flashing
            root.addView(w, 0, new FrameLayout.LayoutParams(-1, -1));
            w.loadUrl(pageUrl);
        }

        void poll() {
            if (finished || view == null || failed) return;
            view.evaluateJavascript("window.freedooomAutoStart && window.freedooomAutoStart()", null);
            view.evaluateJavascript("window.freedooomDrainMedia ? window.freedooomDrainMedia() : '[]'", raw -> {
                if (finished || raw == null || raw.length() < 4 || "null".equals(raw)) return;
                try {
                    String unquoted = new JSONArray("[" + raw + "]").optString(0, "[]");
                    JSONArray items = new JSONArray(unquoted);
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.optJSONObject(i);
                        if (item == null) continue;
                        String mediaUrl = item.optString("url");
                        String kind = item.optString("kind");
                        boolean hls = item.optBoolean("hls", false);
                        String ref = item.optString("referer", originReferer);
                        String playlist = item.optString("playlist", "");
                        if ("sub".equals(kind)) {
                            if (StreamSniffer.isSubtitleCandidate(mediaUrl) && seenSubs.add(mediaUrl)) {
                                StreamSniffer.SubtitleTrack sub = StreamSniffer.parseSubtitleUrl(mediaUrl);
                                if (sub != null) foundSubs.add(sub);
                            }
                        } else if (!StreamSniffer.isNoiseUrl(mediaUrl) && triedUrls.add(mediaUrl)) {
                            String cookie = CookieManager.getInstance().getCookie(mediaUrl);
                            Map<String, String> headers = StreamSniffer.normalizeHeaders(
                                null, ref.isEmpty() ? originReferer : ref, userAgent, cookie);
                            Log.i(TAG, siteName + " JS-drained (hls=" + hls + ", body=" + playlist.length() + ") " + mediaUrl);
                            inspectAsync(mediaUrl, headers, hls || StreamSniffer.isHls(mediaUrl), playlist);
                        }
                    }
                } catch (Exception ignored) {}
            });
        }

        private void inspectAsync(String reqUrl, Map<String, String> headers, boolean forceHls, String inlinePlaylist) {
            if (finished) return;
            if (inlinePlaylist != null && inlinePlaylist.contains("#EXTM3U")) {
                StreamSniffer.StreamInfo parsed = StreamSniffer.parsePlaylist(reqUrl, headers, inlinePlaylist);
                if (parsed != null) {
                    StreamSniffer.StreamInfo tagged = parsed.withSite(siteName, pageUrl);
                    main.post(() -> onCandidateInspected(tagged));
                    return;
                }
            }
            try {
                inspectPool.execute(() -> {
                    if (finished) return;
                    StreamSniffer.StreamInfo info = StreamSniffer.inspect(reqUrl, headers, forceHls);
                    if (info != null && !finished) {
                        StreamSniffer.StreamInfo tagged = info.withSite(siteName, pageUrl);
                        main.post(() -> onCandidateInspected(tagged));
                    } else {
                        Log.w(TAG, siteName + " inspect returned null for " + reqUrl);
                    }
                });
            } catch (Exception ignored) {}
        }

        void destroy() {
            if (view != null) {
                WebView w = view;
                view = null;
                w.stopLoading();
                w.onPause();
                root.removeView(w);
                w.destroy();
            }
        }
    }
}
