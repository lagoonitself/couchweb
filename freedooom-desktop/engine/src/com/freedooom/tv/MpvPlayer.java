package com.freedooom.tv;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Desktop port of the v9 NativePlayer: the same playback decisions (audio-track auto-selection and manual override,
 * healthy-after-5s detection, 10 s resume saves with the 95 % / 15 s completion rule, next-episode prefetch at
 * 80 % or 90 s left and the Up Next countdown, the sustained-rebuffer detector and the 10 s buffering timeout),
 * driving mpv instead of ExoPlayer.
 *
 * mpv runs in the Electron shell; the shell streams its state here as "ticks" (every 500 ms and on every change)
 * and applies the mpv commands and on-screen-control state this class emits. mpv reads the stream through
 * {@link StreamProxy}, which does the parallel HTTP range fetching ExoPlayer's ParallelRangeDataSource did.
 */
final class MpvPlayer {
    private static final AtomicLong SESSIONS = new AtomicLong(System.currentTimeMillis() % 100000L * 1000L);
    private static final double[] SPEEDS = {0.75, 1.0, 1.25, 1.5, 2.0};
    private static final long HEALTHY_ADVANCE_MS = 5000L;

    private static final int STATE_BUFFERING = 2, STATE_READY = 3, STATE_ENDED = 4;

    final long session = SESSIONS.incrementAndGet();
    private final DesktopController activity;
    private final String id;
    private final String title;
    private final String streamUrl;
    private final boolean hls, dash, streamSeekable;
    private final long resumeMs;
    private final Map<String, String> headers;
    private final List<StreamSniffer.SubtitleTrack> externalSubs;
    private final String canonicalTitleId;
    private final String preferredLanguage;
    private final String originalLanguage;
    private final StreamSniffer.AudioEvidence expectedAudioEvidence;
    private final String savedManualAudio;
    private final String nextEpisodeLabel;
    private final String initialNotice;
    private final long attemptId;
    private final long playPressedElapsedMs;
    private final long backendPickedElapsedMs;
    private final boolean warmStart;

    private boolean appliedAutoAudio;
    private boolean manualAudioOverride;
    private boolean reportedAudioNotice;
    private boolean healthyConfirmed;
    private boolean rendered;
    private long firstFramePositionMs = -1L;
    private long firstFrameElapsedMs = -1L;
    private String activeAudioLabel = "";
    private boolean activeAudioUnverified;
    private int fit, speed = 1;
    private long lastSaved = -1;
    private boolean videoAuto = true;

    private boolean nextCountdownCancelled;
    private boolean nextCountdownActive;
    private boolean nextPrefetchSent;
    private int nextCountdownRemainingSec = -1;
    private long countdownGeneration;
    private long rebufferWindowStartMs = 0L;
    private long rebufferEnterMs = 0L;
    private long rebufferWindowTotalMs = 0L;
    private int rebufferWindowCount = 0;
    private boolean seekInProgress;
    private long seekStartedElapsedMs = 0L;
    private long seekFromSec = 0L;
    private long seekTargetSec = 0L;
    private boolean released;
    private boolean errorSent;

    // Live mpv state
    private boolean loaded;
    private double posSec = -1, durSec = -1;
    private boolean paused, cachePaused, seeking, eof, seekable;
    private int videoW, videoH;
    private long droppedFrames;
    private String hwdec = "", vcodec = "";
    private int playbackState = STATE_BUFFERING;
    private List<Track> tracks = new ArrayList<>();
    private final List<Choice> choices = new ArrayList<>();
    private final Map<String, Object> state = new LinkedHashMap<>();
    private String lastOscJson = "";
    private ScheduledFuture<?> timeout;
    private String sid = "";

    MpvPlayer(DesktopController activity, String titleLine, Map<String, Object> movie, long resume,
              Map<String, String> headers, String preferredLanguage, String originalLanguage,
              List<StreamSniffer.SubtitleTrack> externalSubs, String initialNotice,
              StreamSniffer.AudioEvidence expectedAudioEvidence,
              String canonicalTitleId, String savedManualAudio, String nextEpisodeLabel,
              long attemptId, long playPressedElapsedMs, long backendPickedElapsedMs, boolean warmStart) {
        this.activity = activity;
        this.title = titleLine != null ? titleLine : "";
        this.id = MiniJson.str(movie, "id");
        this.streamUrl = MiniJson.str(movie, "stream");
        this.hls = MiniJson.bool(movie, "hls", false);
        this.dash = MiniJson.bool(movie, "dash", false);
        this.streamSeekable = MiniJson.bool(movie, "seekable", true);
        this.resumeMs = Math.max(0L, resume);
        this.headers = headers;
        this.externalSubs = externalSubs != null ? externalSubs : new ArrayList<>();
        this.preferredLanguage = preferredLanguage != null && !preferredLanguage.isEmpty() ? preferredLanguage : "Original";
        this.originalLanguage = originalLanguage != null ? originalLanguage : "";
        this.expectedAudioEvidence = expectedAudioEvidence != null ? expectedAudioEvidence : StreamSniffer.AudioEvidence.UNVERIFIED;
        this.canonicalTitleId = canonicalTitleId != null ? canonicalTitleId : "";
        this.savedManualAudio = savedManualAudio != null ? savedManualAudio : "";
        this.nextEpisodeLabel = nextEpisodeLabel != null ? nextEpisodeLabel : "";
        this.initialNotice = initialNotice;
        this.attemptId = attemptId;
        this.playPressedElapsedMs = playPressedElapsedMs;
        this.backendPickedElapsedMs = backendPickedElapsedMs;
        this.warmStart = warmStart;
        List<Object> speeds = new ArrayList<>();
        for (String s : new String[]{"0.75x", "1x", "1.25x", "1.5x", "2x"}) speeds.add(s);
        List<Object> fits = new ArrayList<>();
        for (String s : new String[]{"Fit", "Zoom to fill", "Stretch"}) fits.add(s);
        state.put("title", this.title);
        state.put("speed", speeds);
        state.put("fit", fits);
    }

    private boolean wantsSpecificLanguage() {
        return !"Original".equalsIgnoreCase(preferredLanguage);
    }

    // ------------------------------------------------------------------------------------------------ lifecycle

    void start() {
        StreamProxy proxy = activity.proxy();
        String playUrl = proxy.register(streamUrl, headers, hls, dash);
        sid = StreamProxy.sidOf(playUrl);
        String targetLang = !savedManualAudio.isEmpty() ? savedManualAudio
            : (wantsSpecificLanguage() ? preferredLanguage : originalLanguage);
        List<Object> alang = new ArrayList<>();
        String iso = StreamSniffer.isoCode(targetLang);
        if (iso != null) {
            alang.add(iso);
            try {
                String iso3 = new Locale(iso).getISO3Language();
                if (iso3 != null && !iso3.isEmpty() && !iso3.equals(iso)) alang.add(iso3);
            } catch (MissingResourceException ignored) {}
        }
        List<Object> subs = new ArrayList<>();
        for (StreamSniffer.SubtitleTrack sub : externalSubs) {
            if (sub == null || sub.url == null || sub.url.isEmpty()) continue;
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("url", proxy.subtitleUrl(sid, sub.url, subtitleExt(sub)));
            s.put("lang", sub.language != null ? sub.language : "");
            s.put("title", sub.label != null ? sub.label : "");
            subs.add(s);
        }
        Map<String, Object> ev = DesktopMain.event("play", "session", session, "url", playUrl, "title", title,
            "start", resumeMs / 1000.0, "alang", alang, "subs", subs, "hls", hls || dash,
            "seekableHint", streamSeekable);
        DesktopMain.emit(ev);
        DesktopMain.log("Player " + session + " opening " + (hls ? "HLS" : dash ? "DASH" : "progressive")
            + " via proxy (" + StreamBackend.safeHost(streamUrl) + ") resume=" + (resumeMs / 1000L) + "s");
        if (initialNotice != null && !initialNotice.isEmpty()) {
            reportedAudioNotice = true;
            showNotice(initialNotice, 8000L);
        }
        enterState(STATE_BUFFERING);
        refresh();
    }

    private static String subtitleExt(StreamSniffer.SubtitleTrack sub) {
        String mime = sub.mimeType != null ? sub.mimeType.toLowerCase(Locale.ROOT) : "";
        if (mime.contains("subrip") || mime.contains("srt")) return "srt";
        if (mime.contains("ass") || mime.contains("ssa")) return "ass";
        if (mime.contains("ttml")) return "ttml";
        String path = sub.url.toLowerCase(Locale.ROOT);
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        if (path.endsWith(".srt")) return "srt";
        if (path.endsWith(".ass") || path.endsWith(".ssa")) return "ass";
        return "vtt";
    }

    void release() {
        if (released) return;
        save(true);
        released = true;
        cancelTimeout();
        countdownGeneration++;
        DesktopMain.emit(DesktopMain.event("stop", "session", session));
        if (!sid.isEmpty()) activity.proxy().remove(sid);
    }

    // ------------------------------------------------------------------------------------------------ queries

    long currentPositionMs() {
        if (!loaded || posSec < 0) return resumeMs;
        return Math.max(0L, Math.round(posSec * 1000.0));
    }

    private long durationMs() {
        return durSec > 0 ? Math.round(durSec * 1000.0) : -1L;
    }

    boolean hasRenderedFirstFrame() {
        return rendered;
    }

    boolean isSeekable() {
        return loaded && seekable;
    }

    private boolean isPlaying() {
        return playbackState == STATE_READY && !paused;
    }

    // ------------------------------------------------------------------------------------------------ mpv state

    void onTick(Map<String, Object> t) {
        if (released) return;
        boolean wasLoaded = loaded;
        loaded = MiniJson.bool(t, "loaded", loaded);
        if (t.containsKey("pos")) posSec = MiniJson.numDouble(t, "pos", posSec);
        if (t.containsKey("dur")) durSec = MiniJson.numDouble(t, "dur", durSec);
        paused = MiniJson.bool(t, "paused", paused);
        cachePaused = MiniJson.bool(t, "cache", cachePaused);
        seeking = MiniJson.bool(t, "seeking", seeking);
        eof = MiniJson.bool(t, "eof", eof);
        seekable = MiniJson.bool(t, "seekable", seekable);
        videoW = MiniJson.numInt(t, "w", videoW);
        videoH = MiniJson.numInt(t, "h", videoH);
        droppedFrames = MiniJson.numLong(t, "dropped", droppedFrames);
        if (t.containsKey("hwdec")) hwdec = MiniJson.str(t, "hwdec");
        if (t.containsKey("vcodec")) vcodec = MiniJson.str(t, "vcodec");
        if (!wasLoaded && loaded) {
            DesktopMain.log("Player " + session + " loaded: seekable=" + seekable + " dur=" + Math.round(durSec) + "s");
        }
        List<Object> tl = MiniJson.asArray(t.get("tracks"));
        boolean tracksChanged = false;
        if (tl != null) {
            tracks = Track.parse(tl);
            tracksChanged = true;
        }
        if (!rendered && MiniJson.bool(t, "rendered", false)) onRenderedFirstFrame();

        int newState = eof ? STATE_ENDED : (!loaded || cachePaused || seeking) ? STATE_BUFFERING : STATE_READY;
        if (newState != playbackState) {
            if (newState == STATE_ENDED && isPrematureEnd()) {
                onPlayerError("stream ended early at " + Math.round(posSec) + "s of " + Math.round(durSec) + "s");
                return;
            }
            enterState(newState);
            if (released) return;
        }
        if (tracksChanged || (!wasLoaded && loaded)) onTracksChanged();
        tick();
    }

    /** A dropped CDN connection reaches mpv as end-of-file; ExoPlayer reported it as an IO error. */
    private boolean isPrematureEnd() {
        return durSec > 60 && posSec >= 0 && posSec < durSec - 15 && posSec < durSec * 0.95;
    }

    void onPlayerError(String reason) {
        if (released || errorSent) return;
        errorSent = true;
        String r = reason != null ? reason.toLowerCase(Locale.ROOT) : "";
        int code = 0;
        if (r.contains("decod") || r.contains("video output") || r.contains("unsupported")) {
            code = DesktopController.ERROR_CODE_DECODING_FAILED;
        }
        DesktopMain.log("Telemetry attempt=" + attemptId + " failureStage=mpv_" + reason + " posMs=" + currentPositionMs());
        reportProblem(String.valueOf(reason));
        int errorCode = code;
        activity.post(() -> activity.nativeError(this, errorCode));
    }

    private void reportProblem(String what) {
        StreamProxy.Session ps = activity.proxy().session(sid);
        DesktopMain.activity("error", what, "position", currentPositionMs() / 1000L, "started", rendered,
            "seeking", seekInProgress, "mbps", Math.round((ps != null ? ps.lastMbps : 0.0) * 10.0) / 10.0,
            "dropped", droppedFrames, "videoDecoder", vcodec + " " + hwdec, "video", videoW + "x" + videoH);
    }

    private void tick() {
        long pos = currentPositionMs();
        long dur = durationMs();
        if (rendered && !healthyConfirmed && isPlaying() && firstFramePositionMs >= 0L) {
            long advanced = pos - firstFramePositionMs;
            long wall = DesktopController.uptimeMillis() - firstFrameElapsedMs;
            if (advanced >= HEALTHY_ADVANCE_MS || (advanced >= 3500L && wall >= HEALTHY_ADVANCE_MS)) {
                healthyConfirmed = true;
                long totalMs = playPressedElapsedMs > 0 ? (DesktopController.uptimeMillis() - playPressedElapsedMs) : 0L;
                StreamProxy.Session ps = activity.proxy().session(sid);
                DesktopMain.log("Telemetry attempt=" + attemptId + " healthy5sMs=" + totalMs
                    + " warm=" + warmStart + " audio=" + activeAudioLabel
                    + " vcodec=" + vcodec + " hwdec=" + hwdec
                    + " dropped=" + droppedFrames
                    + " cdnMbps=" + String.format(Locale.ROOT, "%.1f", ps != null ? ps.lastMbps : 0.0)
                    + " workers=" + (ps != null ? ps.lastWorkers : 0));
                DesktopMain.activity("playing", null, "ms", totalMs, "warm", warmStart, "audio", activeAudioLabel,
                    "video", videoW + "x" + videoH, "videoDecoder", vcodec + " " + hwdec, "dropped", droppedFrames,
                    "mbps", Math.round((ps != null ? ps.lastMbps : 0.0) * 10.0) / 10.0);
                activity.onPlaybackHealthy(this);
            }
        }
        if (seekInProgress && playbackState == STATE_READY && isPlaying()
                && seekStartedElapsedMs > 0L && (DesktopController.uptimeMillis() - seekStartedElapsedMs) >= 120L) {
            logSeekReady("Seek ready (buffered)");
        }
        if (isPlaying() && Math.abs(pos - lastSaved) >= 10000L) save(false);
        if (!nextEpisodeLabel.isEmpty() && !nextPrefetchSent && rendered && dur > 60000L
                && (pos >= dur - 90000L || pos * 100L / dur >= 80L)) {
            nextPrefetchSent = true;
            activity.prefetchNextEpisodeIfReady(this);
        }
        if (!nextEpisodeLabel.isEmpty() && !nextCountdownCancelled && !nextCountdownActive
                && rendered && dur > 60000L && pos >= dur - 20000L) {
            startNextEpisodeCountdown(10);
        }
        refresh();
    }

    private void logSeekReady(String what) {
        long seekMs = DesktopController.uptimeMillis() - seekStartedElapsedMs;
        long landedSec = Math.max(0L, currentPositionMs() / 1000L);
        StreamProxy.Session ps = activity.proxy().session(sid);
        DesktopMain.log(what + ": from=" + seekFromSec + "s to=" + seekTargetSec
            + "s landed=" + landedSec + "s readyMs=" + seekMs
            + " cdnMbps=" + String.format(Locale.ROOT, "%.1f", ps != null ? ps.lastMbps : 0.0)
            + " workers=" + (ps != null ? ps.lastWorkers : 0) + " dropped=" + droppedFrames);
        seekInProgress = false;
        seekStartedElapsedMs = 0L;
    }

    private void cancelTimeout() {
        if (timeout != null) {
            timeout.cancel(false);
            timeout = null;
        }
    }

    /** ExoPlayer onPlaybackStateChanged() equivalent. */
    private void enterState(int s) {
        playbackState = s;
        cancelTimeout();
        boolean buffering = s == STATE_BUFFERING;
        long now = DesktopController.uptimeMillis();
        if (buffering) {
            if (rendered && !seekInProgress) {
                rebufferEnterMs = now;
                if (rebufferWindowStartMs == 0L || now - rebufferWindowStartMs > 35000L) {
                    rebufferWindowStartMs = now;
                    rebufferWindowCount = 1;
                    rebufferWindowTotalMs = 0L;
                } else {
                    rebufferWindowCount++;
                }
            }
            timeout = activity.main.schedule(() -> activity.post(() -> {
                if (!released && playbackState == STATE_BUFFERING) {
                    DesktopMain.log("Player " + session + " buffering for 10s -> failing over");
                    reportProblem("Buffering timeout");
                    activity.nativeError(this, 0);
                }
            }), 10000L, TimeUnit.MILLISECONDS);
        } else {
            if (seekInProgress && s == STATE_READY) logSeekReady("Seek ready");
            if (rendered && rebufferEnterMs > 0L) {
                rebufferWindowTotalMs += Math.max(0L, now - rebufferEnterMs);
                rebufferEnterMs = 0L;
                // Sustained mid-playback stutter detector: >=3 rebuffers totaling >=5s inside 35s -> auto-switch mirror
                if (rebufferWindowCount >= 3 && rebufferWindowTotalMs >= 5000L) {
                    StreamProxy.Session ps = activity.proxy().session(sid);
                    DesktopMain.log("Sustained rebuffering detected (" + rebufferWindowCount + "x, "
                        + rebufferWindowTotalMs + "ms in 35s, cdnMbps="
                        + String.format(Locale.ROOT, "%.1f", ps != null ? ps.lastMbps : 0.0) + ") -> failing over");
                    reportProblem("Kept rebuffering");
                    rebufferWindowCount = 0;
                    rebufferWindowTotalMs = 0L;
                    activity.post(() -> activity.nativeError(this, 0));
                    return;
                }
            }
        }
        if (s == STATE_ENDED) {
            save(false);
            refresh();
            if (!nextEpisodeLabel.isEmpty() && !nextCountdownCancelled) {
                startNextEpisodeCountdown(6);
            }
        }
    }

    private void onRenderedFirstFrame() {
        rendered = true;
        firstFramePositionMs = currentPositionMs();
        firstFrameElapsedMs = DesktopController.uptimeMillis();
        long ffMs = playPressedElapsedMs > 0 ? (firstFrameElapsedMs - playPressedElapsedMs) : 0L;
        long beMs = (playPressedElapsedMs > 0 && backendPickedElapsedMs >= playPressedElapsedMs)
            ? (backendPickedElapsedMs - playPressedElapsedMs) : 0L;
        DesktopMain.log("Telemetry attempt=" + attemptId + " warm=" + warmStart
            + " backendMs=" + beMs + " firstFrameMs=" + ffMs
            + " video=" + videoW + "x" + videoH + " (" + qualityTagFor(videoW, videoH) + ")"
            + " vcodec=" + vcodec + " hwdec=" + hwdec + " audio=" + activeAudioLabel);
    }

    // ------------------------------------------------------------------------------------------------ saves

    void save(boolean finished) {
        if (!rendered || durationMs() <= 0) return;
        long position = currentPositionMs();
        long duration = durationMs();
        lastSaved = position;
        boolean completed = position >= duration - 15000L || (duration > 0 && position * 100L / duration >= 95L);
        long seconds = position < 5000L || completed ? 0L : position / 1000L;
        activity.savePosition(id, seconds, duration / 1000L, completed, finished);
        DesktopMain.activity("progress", null, "position", position / 1000L, "duration", duration / 1000L, "stopped", finished);
    }

    // ------------------------------------------------------------------------------------------------ up next

    boolean cancelNextCountdown() {
        if (!nextCountdownActive) return false;
        nextCountdownActive = false;
        nextCountdownCancelled = true;
        countdownGeneration++;
        state.remove("next");
        refresh();
        return true;
    }

    void triggerNextNow() {
        if (!nextCountdownActive) return;
        nextCountdownActive = false;
        countdownGeneration++;
        state.remove("next");
        activity.playNextEpisodeFromPlayer(this);
    }

    private void startNextEpisodeCountdown(int seconds) {
        if (nextEpisodeLabel.isEmpty() || nextCountdownCancelled) return;
        nextCountdownActive = true;
        nextCountdownRemainingSec = seconds;
        long gen = ++countdownGeneration;
        activity.post(() -> countdownStep(gen));
    }

    private void countdownStep(long gen) {
        if (gen != countdownGeneration || released || !nextCountdownActive || nextCountdownCancelled) return;
        if (nextCountdownRemainingSec <= 0) {
            nextCountdownActive = false;
            state.remove("next");
            activity.playNextEpisodeFromPlayer(this);
            return;
        }
        Map<String, Object> next = new LinkedHashMap<>();
        next.put("label", nextEpisodeLabel);
        next.put("seconds", nextCountdownRemainingSec);
        state.put("next", next);
        refresh();
        nextCountdownRemainingSec--;
        activity.postDelayed(() -> countdownStep(gen), 1000L);
    }

    void showNotice(String message, long durationMs) {
        if (message == null || message.isEmpty()) return;
        DesktopMain.emit(DesktopMain.event("notice", "session", session, "text", message, "ms", durationMs));
        DesktopMain.log("Notice: " + message);
    }

    void setSources(List<Object> labels, int activeIndex) {
        state.put("sources", labels);
        state.put("sourcesIndex", activeIndex);
        refresh();
    }

    // ------------------------------------------------------------------------------------------------ tracks

    static final class Track {
        int id;
        String type = "";
        String lang = "";
        String title = "";
        String codec = "";
        int w, h, channels;
        boolean selected, external, image;

        static List<Track> parse(List<Object> raw) {
            List<Track> out = new ArrayList<>();
            for (Object o : raw) {
                Map<String, Object> m = MiniJson.asObject(o);
                if (m == null) continue;
                Track t = new Track();
                t.id = MiniJson.numInt(m, "id", -1);
                t.type = MiniJson.str(m, "type");
                t.lang = MiniJson.str(m, "lang");
                t.title = MiniJson.str(m, "title");
                t.codec = MiniJson.str(m, "codec");
                t.w = MiniJson.numInt(m, "w", 0);
                t.h = MiniJson.numInt(m, "h", 0);
                t.channels = MiniJson.numInt(m, "ch", 0);
                t.selected = MiniJson.bool(m, "selected", false);
                t.external = MiniJson.bool(m, "external", false);
                t.image = MiniJson.bool(m, "image", false) || MiniJson.bool(m, "albumart", false);
                if (t.id >= 0) out.add(t);
            }
            return out;
        }
    }

    private static final class Choice {
        final Track track;
        final String label;
        Choice(Track track, String label) {
            this.track = track;
            this.label = label;
        }
    }

    private static String qualityTagFor(int w, int h) {
        int eff = StreamSniffer.effectiveHeight(w, h);
        if (eff >= 2000) return "4K";
        if (eff >= 1400) return "1440p";
        if (eff >= 1000) return "1080p";
        if (eff >= 700) return "720p";
        return eff > 0 ? (eff + "p") : "";
    }

    /** Canonical language if the track carries trustworthy evidence; null for und/blank/Original/Default. */
    private static String verifiedTrackLanguage(Track t) {
        if (t == null) return null;
        String byLang = StreamSniffer.canonicalLanguage(t.lang);
        if (byLang != null) return byLang;
        return StreamSniffer.canonicalLanguage(t.title);
    }

    private static String audioDisplayName(Track t, int ordinal) {
        String verified = verifiedTrackLanguage(t);
        if (verified != null) return verified;
        String label = t != null ? t.title : null;
        if (label != null && !label.trim().isEmpty()
                && !"und".equalsIgnoreCase(label.trim())
                && !"original".equalsIgnoreCase(label.trim())
                && !"default".equalsIgnoreCase(label.trim())) {
            return label.trim();
        }
        return "Audio unverified (Track " + ordinal + ")";
    }

    private int addTracks(String type, String key) {
        List<Choice> options = new ArrayList<>();
        for (Track t : tracks) {
            if (!type.equals(t.type)) continue;
            String label;
            if ("video".equals(type)) {
                if (t.image || (t.h <= 0 && t.w <= 0)) continue;
                String qTag = qualityTagFor(t.w, t.h);
                label = (!qTag.isEmpty() ? qTag + "  (" : "") + t.w + "x" + t.h + (!qTag.isEmpty() ? ")" : "");
            } else if ("audio".equals(type)) {
                label = audioDisplayName(t, options.size() + 1);
                if (t.channels > 0) label += "  " + t.channels + "ch";
            } else {
                label = t.title;
                if (label == null || label.isEmpty()) {
                    String canonSub = StreamSniffer.canonicalLanguage(t.lang);
                    label = canonSub != null ? canonSub : (t.lang == null || t.lang.isEmpty() || "und".equalsIgnoreCase(t.lang)
                        ? "Track " + (options.size() + 1)
                        : Locale.forLanguageTag(t.lang).getDisplayName(Locale.ENGLISH));
                }
            }
            int duplicate = -1;
            for (int j = 0; j < options.size(); j++) {
                if (options.get(j).label.equals(label)) duplicate = j;
            }
            Choice item = new Choice(t, label);
            if (duplicate < 0) options.add(item);
            else if (t.selected) options.set(duplicate, item);
        }
        if ("video".equals(type)) {
            options.sort((a, b) -> {
                int ea = StreamSniffer.effectiveHeight(a.track.w, a.track.h);
                int eb = StreamSniffer.effectiveHeight(b.track.w, b.track.h);
                if (eb != ea) return Integer.compare(eb, ea);
                long pa = (long) a.track.w * a.track.h, pb = (long) b.track.w * b.track.h;
                return Long.compare(pb, pa);
            });
        }
        List<Object> labels = new ArrayList<>();
        int selected = -1;
        if (!options.isEmpty() && !"audio".equals(type)) {
            labels.add("video".equals(type) ? "Best (Auto)" : "Off");
            selected = 0;
        }
        boolean auto = "video".equals(type) && videoAuto;
        if ("audio".equals(type)) {
            activeAudioLabel = "";
            activeAudioUnverified = false;
        }
        for (Choice item : options) {
            if (!auto && item.track.selected) selected = labels.size();
            if ("audio".equals(type) && item.track.selected) {
                String verified = verifiedTrackLanguage(item.track);
                if (verified != null) {
                    activeAudioLabel = verified;
                    activeAudioUnverified = false;
                } else {
                    activeAudioLabel = "Audio unverified";
                    activeAudioUnverified = true;
                }
            }
            labels.add(item.label);
        }
        choices.addAll(options);
        state.put(key, labels);
        state.put(key + "Index", selected);
        return options.size();
    }

    private void onTracksChanged() {
        if (released) return;
        choices.clear();
        int audioCount = addTracks("audio", "audio");
        addTracks("sub", "subs");
        addTracks("video", "quality");

        // Respect user's explicit manual audio override on all subsequent track updates
        if (loaded && audioCount > 0 && !manualAudioOverride) {
            if (!savedManualAudio.isEmpty()) {
                int manualIdx = findTrackIndex("audio", savedManualAudio);
                if (manualIdx >= 0) {
                    manualAudioOverride = true;
                    appliedAutoAudio = true;
                    select("audio", manualIdx, false);
                    return;
                }
            }
            if (!appliedAutoAudio) {
                if (wantsSpecificLanguage()) {
                    int audioIdx = findTrackIndex("audio", preferredLanguage);
                    if (audioIdx >= 0) {
                        appliedAutoAudio = true;
                        DesktopMain.log("Requesting preferred audio index " + audioIdx + " (" + preferredLanguage + ")");
                        select("audio", audioIdx, false);
                        return;
                    }
                    if (!originalLanguage.isEmpty()) {
                        int origIdx = findTrackIndex("audio", originalLanguage);
                        if (origIdx >= 0) {
                            appliedAutoAudio = true;
                            select("audio", origIdx, false);
                            if (!reportedAudioNotice) {
                                reportedAudioNotice = true;
                                showNotice(preferredLanguage + " audio unavailable · Playing " + originalLanguage, 8000L);
                            }
                            return;
                        }
                    }
                    if (!reportedAudioNotice) {
                        reportedAudioNotice = true;
                        if (activeAudioUnverified) {
                            if (expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                                showNotice(preferredLanguage + " audio unverified · Use Audio or Streams", 8000L);
                            }
                        } else if (!activeAudioLabel.isEmpty()
                                && !StreamSniffer.matchesLanguage(activeAudioLabel, preferredLanguage)) {
                            showNotice(preferredLanguage + " audio unavailable · Playing " + activeAudioLabel, 8000L);
                        }
                    }
                } else if (!originalLanguage.isEmpty()) {
                    int origIdx = findTrackIndex("audio", originalLanguage);
                    if (origIdx >= 0) {
                        appliedAutoAudio = true;
                        DesktopMain.log("Requesting original audio index " + origIdx + " (" + originalLanguage + ")");
                        select("audio", origIdx, false);
                        return;
                    }
                    if (!reportedAudioNotice && activeAudioUnverified
                            && expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                        reportedAudioNotice = true;
                        showNotice("Audio unverified · Use Audio or Streams", 7000L);
                    }
                } else if (!reportedAudioNotice && activeAudioUnverified
                        && expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                    reportedAudioNotice = true;
                    showNotice("Audio unverified · Use Audio or Streams", 6500L);
                }
            }
        }
        refresh();
    }

    private int findTrackIndex(String type, String language) {
        if (language == null || language.isEmpty()) return -1;
        int idx = 0;
        for (Choice choice : choices) {
            if (!type.equals(choice.track.type)) continue;
            String tagged = StreamSniffer.canonicalLanguage(choice.track.lang);
            if (tagged != null ? StreamSniffer.matchesLanguage(tagged, language)
                    : (StreamSniffer.matchesLanguage(choice.label, language)
                        || StreamSniffer.matchesLanguage(choice.track.title, language))) {
                return idx;
            }
            idx++;
        }
        return -1;
    }

    private void select(String type, int index, boolean isManualUserChoice) {
        Choice picked = null;
        if (index >= 0) {
            int cur = index;
            for (Choice choice : choices) {
                if (!type.equals(choice.track.type) || cur-- != 0) continue;
                picked = choice;
                break;
            }
        }
        String prop = "audio".equals(type) ? "aid" : "sub".equals(type) ? "sid" : "vid";
        if (picked != null) {
            if (!"audio".equals(type) || !picked.track.selected) mpv("set_property", prop, picked.track.id);
            if ("video".equals(type)) videoAuto = false;
        } else if ("sub".equals(type)) {
            mpv("set_property", "sid", "no");
        } else if ("video".equals(type)) {
            videoAuto = true;
            mpv("set_property", "vid", "auto");
        }
        // Never report an audio switch until mpv confirms its selected track.
        if (!"audio".equals(type) && (picked != null || "sub".equals(type))) {
            for (Track t : tracks) {
                if (type.equals(t.type)) t.selected = picked != null && t == picked.track;
            }
        }
        if (isManualUserChoice && "audio".equals(type) && picked != null) {
            manualAudioOverride = true;
            String verified = verifiedTrackLanguage(picked.track);
            String persist = verified != null ? verified : picked.label;
            activity.onManualAudioSelected(canonicalTitleId, persist);
        }
        if ("audio".equals(type)) {
            refresh();
        } else {
            onTracksChanged();
        }
    }

    // ------------------------------------------------------------------------------------------------ controls

    void control(String command) {
        if (released || command == null) return;
        String[] parts = command.split(":", 2);
        int index = 0;
        if (parts.length == 2) {
            try { index = (int) Math.round(Double.parseDouble(parts[1])); } catch (NumberFormatException e) { return; }
        }
        boolean ended = playbackState == STATE_ENDED;
        switch (parts[0]) {
            case "toggle":
                if (nextCountdownActive) { triggerNextNow(); return; }
                if (!paused && !ended) { pause(); break; }
                // fall through
            case "play":
                if (ended) {
                    mpv("seek", 0, "absolute");
                    eof = false;
                }
                mpv("set_property", "pause", false);
                paused = false;
                break;
            case "pause":
                pause();
                break;
            case "seek":
                if (!isSeekable()) {
                    showNotice("Seeking unavailable · Open Streams to switch", 6000L);
                    break;
                }
                beginSeek(Math.max(0L, index));
                mpv("seek", Math.max(0, index), "absolute");
                break;
            case "forward":
                if (!isSeekable()) {
                    showNotice("Seeking unavailable · Open Streams to switch", 6000L);
                    break;
                }
                beginSeek(Math.max(0L, currentPositionMs() / 1000L) + 10L);
                mpv("seek", 10, "relative");
                break;
            case "rewind":
                if (!isSeekable()) {
                    showNotice("Seeking unavailable · Open Streams to switch", 6000L);
                    break;
                }
                beginSeek(Math.max(0L, currentPositionMs() / 1000L - 10L));
                mpv("seek", -10, "relative");
                break;
            case "audio":
                select("audio", index, true);
                break;
            case "subs":
                select("sub", index - 1, true);
                break;
            case "quality":
                select("video", index - 1, true);
                break;
            case "speed":
                if (index < 0 || index >= SPEEDS.length) break;
                speed = index;
                mpv("set_property", "speed", SPEEDS[index]);
                break;
            case "fit":
                if (index < 0 || index > 2) break;
                fit = index;
                mpv("set_property", "keepaspect", fit != 2);
                mpv("set_property", "panscan", fit == 1 ? 1.0 : 0.0);
                break;
            case "sources":
                activity.selectSource(index);
                return;
            default:
                return;
        }
        refresh();
    }

    private void beginSeek(long targetSec) {
        seekFromSec = Math.max(0L, currentPositionMs() / 1000L);
        seekTargetSec = targetSec;
        seekStartedElapsedMs = DesktopController.uptimeMillis();
        seekInProgress = true;
        DesktopMain.log("Seek requested: from=" + seekFromSec + "s to=" + seekTargetSec + "s");
    }

    void pause() {
        mpv("set_property", "pause", true);
        paused = true;
        save(false);
    }

    private void mpv(Object... args) {
        List<Object> list = new ArrayList<>();
        for (Object a : args) list.add(a);
        DesktopMain.emit(DesktopMain.event("mpv", "session", session, "args", list));
    }

    private void refresh() {
        if (released) return;
        String qTag = qualityTagFor(videoW, videoH);
        state.put("duration", durSec > 0 ? Math.round(durSec) : 0);
        state.put("seekable", isSeekable());
        state.put("width", videoW);
        state.put("height", videoH);
        state.put("qualityTag", qTag);
        state.put("activeAudio", activeAudioLabel);
        state.put("speedIndex", speed);
        state.put("fitIndex", fit);
        state.put("ended", playbackState == STATE_ENDED);
        state.put("paused", paused || playbackState == STATE_ENDED);
        state.put("buffering", playbackState == STATE_BUFFERING);
        String json = MiniJson.stringify(state);
        if (!json.equals(lastOscJson)) {
            lastOscJson = json;
            DesktopMain.emit(DesktopMain.event("osc", "session", session, "state", new LinkedHashMap<>(state)));
        }
    }
}
