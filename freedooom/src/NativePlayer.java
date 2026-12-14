package com.freedooom.tv;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.mkv.MatroskaExtractor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class NativePlayer extends FrameLayout implements Player.Listener {
    private static final String TAG = "FreedooomNative";
    private static final float[] SPEEDS = {0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final long HEALTHY_ADVANCE_MS = 5000L;

    private final String id;
    private final String canonicalTitleId;
    private final String preferredLanguage;
    private final String originalLanguage;
    private final StreamSniffer.AudioEvidence expectedAudioEvidence;
    private final String savedManualAudio;
    private final String nextEpisodeLabel;
    private final long attemptId;
    private final long playPressedElapsedMs;
    private final long backendPickedElapsedMs;
    private final boolean warmStart;

    private boolean appliedAutoAudio;
    private boolean manualAudioOverride;
    private boolean reportedAudioNotice;
    private boolean unsupportedAudioFailoverSent;
    private boolean healthyConfirmed;
    private boolean rendered;
    private long firstFramePositionMs = -1L;
    private long firstFrameElapsedMs = -1L;
    private int lastErrorCode = 0;
    private String activeAudioLabel = "";
    private boolean activeAudioUnverified;
    private int fit, speed = 1;
    private long lastSaved = -1;

    private boolean nextCountdownCancelled;
    private boolean nextCountdownActive;
    private int nextCountdownRemainingSec = -1;

    private final MainActivity activity;
    private final PlayerControls controls;
    private final ExoPlayer engine;
    private final SurfaceView video;
    private final ProgressBar loading;
    private final TextView subtitles;
    private final TextView banner;
    private final TextView nextCard;
    private final List<Choice> choices = new ArrayList<>();
    private final JSONObject state = new JSONObject();
    private final Runnable timeout;
    private final Runnable hideBanner;
    private final Runnable nextCountdownStep = new Runnable() {
        @Override public void run() {
            if (!nextCountdownActive || nextCountdownCancelled) return;
            if (nextCountdownRemainingSec <= 0) {
                nextCountdownActive = false;
                nextCard.setVisibility(GONE);
                activity.playNextEpisodeFromPlayer(NativePlayer.this);
                return;
            }
            nextCard.setText("Up Next: " + nextEpisodeLabel + "  ·  Playing in "
                + nextCountdownRemainingSec + "s   ·   OK: Play now   ·   Back: Cancel");
            nextCountdownRemainingSec--;
            postDelayed(this, 1000L);
        }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            long pos = engine.getCurrentPosition();
            long dur = engine.getDuration();
            if (rendered && !healthyConfirmed && engine.isPlaying() && firstFramePositionMs >= 0L) {
                long advanced = pos - firstFramePositionMs;
                long wall = SystemClock.uptimeMillis() - firstFrameElapsedMs;
                if (advanced >= HEALTHY_ADVANCE_MS || (advanced >= 3500L && wall >= HEALTHY_ADVANCE_MS)) {
                    healthyConfirmed = true;
                    long totalMs = playPressedElapsedMs > 0 ? (SystemClock.uptimeMillis() - playPressedElapsedMs) : 0L;
                    Log.i(TAG, "Telemetry attempt=" + attemptId + " healthy5sMs=" + totalMs
                        + " warm=" + warmStart + " audio=" + activeAudioLabel);
                    activity.onPlaybackHealthy(NativePlayer.this);
                }
            }
            if (engine.isPlaying() && Math.abs(pos - lastSaved) >= 10000L) save(false);
            if (!nextEpisodeLabel.isEmpty() && !nextCountdownCancelled && !nextCountdownActive
                    && rendered && dur > 60000L && pos >= dur - 20000L) {
                startNextEpisodeCountdown(10);
            }
            postDelayed(this, 500);
        }
    };

    NativePlayer(MainActivity activity, PlayerControls controls, JSONObject movie, long resume) {
        this(activity, controls, movie, resume, Collections.emptyMap(), null, "",
            Collections.emptyList(), null, StreamSniffer.AudioEvidence.UNVERIFIED,
            "", "", "", 0L, 0L, 0L, false);
    }

    NativePlayer(MainActivity activity, PlayerControls controls, JSONObject movie, long resume,
                 Map<String, String> headers, String preferredLanguage,
                 List<StreamSniffer.SubtitleTrack> externalSubs) {
        this(activity, controls, movie, resume, headers, preferredLanguage, "",
            externalSubs, null, StreamSniffer.AudioEvidence.UNVERIFIED,
            "", "", "", 0L, 0L, 0L, false);
    }

    NativePlayer(MainActivity activity, PlayerControls controls, JSONObject movie, long resume,
                 Map<String, String> headers, String preferredLanguage, String originalLanguage,
                 List<StreamSniffer.SubtitleTrack> externalSubs, String initialNotice,
                 StreamSniffer.AudioEvidence expectedAudioEvidence,
                 String canonicalTitleId, String savedManualAudio, String nextEpisodeLabel,
                 long attemptId, long playPressedElapsedMs, long backendPickedElapsedMs, boolean warmStart) {
        super(activity);
        this.activity = activity;
        this.controls = controls;
        this.preferredLanguage = preferredLanguage != null && !preferredLanguage.isEmpty() ? preferredLanguage : "Original";
        this.originalLanguage = originalLanguage != null ? originalLanguage : "";
        this.expectedAudioEvidence = expectedAudioEvidence != null ? expectedAudioEvidence : StreamSniffer.AudioEvidence.UNVERIFIED;
        this.canonicalTitleId = canonicalTitleId != null ? canonicalTitleId : "";
        this.savedManualAudio = savedManualAudio != null ? savedManualAudio : "";
        this.nextEpisodeLabel = nextEpisodeLabel != null ? nextEpisodeLabel : "";
        this.attemptId = attemptId;
        this.playPressedElapsedMs = playPressedElapsedMs;
        this.backendPickedElapsedMs = backendPickedElapsedMs;
        this.warmStart = warmStart;
        id = movie.optString("id");
        try {
            state.put("speed", new JSONArray().put("0.75x").put("1x").put("1.25x").put("1.5x").put("2x"));
            state.put("fit", new JSONArray().put("Fit").put("Zoom to fill").put("Stretch"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        timeout = () -> activity.nativeError(this, 0);
        setBackgroundColor(0xff000000);
        video = new SurfaceView(activity);
        addView(video);

        subtitles = new TextView(activity);
        subtitles.setTextColor(0xffffffff);
        subtitles.setBackgroundColor(0xbb000000);
        subtitles.setTextSize(22);
        subtitles.setGravity(Gravity.CENTER);
        subtitles.setPadding(16, 4, 16, 4);
        subtitles.setVisibility(GONE);
        addView(subtitles, new LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM));

        banner = new TextView(activity);
        banner.setTextColor(0xff091411);
        banner.setTextSize(17);
        banner.setTypeface(Typeface.DEFAULT_BOLD);
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(24), dp(12), dp(24), dp(12));
        GradientDrawable bannerBg = new GradientDrawable();
        bannerBg.setColor(0xf281f5c7);
        bannerBg.setCornerRadius(dp(99));
        banner.setBackground(bannerBg);
        banner.setVisibility(GONE);
        LayoutParams bannerLp = new LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        bannerLp.topMargin = dp(32);
        addView(banner, bannerLp);
        hideBanner = () -> banner.animate().alpha(0f).setDuration(300)
            .withEndAction(() -> banner.setVisibility(GONE)).start();

        nextCard = new TextView(activity);
        nextCard.setTextColor(0xfffafafa);
        nextCard.setTextSize(16);
        nextCard.setTypeface(Typeface.DEFAULT_BOLD);
        nextCard.setGravity(Gravity.CENTER);
        nextCard.setPadding(dp(22), dp(12), dp(22), dp(12));
        GradientDrawable nextBg = new GradientDrawable();
        nextBg.setColor(0xeb10161e);
        nextBg.setStroke(dp(2), 0xff81f5c7);
        nextBg.setCornerRadius(dp(14));
        nextCard.setBackground(nextBg);
        nextCard.setVisibility(GONE);
        LayoutParams nextLp = new LayoutParams(-2, -2, Gravity.END | Gravity.BOTTOM);
        nextLp.rightMargin = dp(40);
        nextLp.bottomMargin = dp(48);
        addView(nextCard, nextLp);

        loading = new ProgressBar(activity);
        loading.setContentDescription("Loading " + movie.optString("name"));
        addView(loading, new LayoutParams(-2, -2, Gravity.CENTER));

        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(8000)
            .setReadTimeoutMs(14000);
        if (headers != null && !headers.isEmpty()) {
            String ua = headers.get("User-Agent");
            if (ua != null && !ua.isEmpty()) http.setUserAgent(ua);
            http.setDefaultRequestProperties(headers);
        }
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(15000, 50000, 1500, 3000)
            .build();
        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(activity)
            .setEnableDecoderFallback(true);
        String streamUrl = movie.optString("stream");
        DefaultExtractorsFactory extractors = new DefaultExtractorsFactory();
        if (streamUrl.contains("video-downloads.googleusercontent.com")) {
            extractors.setMatroskaExtractorFlags(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES);
        }
        engine = new ExoPlayer.Builder(activity, renderersFactory)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(new DefaultMediaSourceFactory(new StripPrefixDataSource.Factory(http), extractors))
            .build();
        engine.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onAudioInputFormatChanged(EventTime time, Format format, DecoderReuseEvaluation reuse) {
                Log.i(TAG, "Audio input lang=" + format.language + " label=" + format.label + " ch=" + format.channelCount);
            }
            @Override public void onVideoInputFormatChanged(EventTime time, Format format, DecoderReuseEvaluation reuse) {
                Log.i(TAG, "Video input " + format.width + "x" + format.height + " bitrate=" + format.bitrate);
            }
        });
        engine.setAudioAttributes(AudioAttributes.DEFAULT, true);
        TrackSelectionParameters.Builder params = engine.getTrackSelectionParameters().buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .clearViewportSizeConstraints()
            .setMaxVideoSize(Integer.MAX_VALUE, Integer.MAX_VALUE)
            .setMaxVideoBitrate(Integer.MAX_VALUE)
            .setForceHighestSupportedBitrate(true);
        String targetLang = !this.savedManualAudio.isEmpty() ? this.savedManualAudio
            : (wantsSpecificLanguage() ? this.preferredLanguage : this.originalLanguage);
        String targetIso = StreamSniffer.isoCode(targetLang);
        if (targetIso != null) params.setPreferredAudioLanguage(targetIso);
        engine.setTrackSelectionParameters(params.build());
        engine.setVideoSurfaceView(video);
        engine.addListener(this);

        MediaItem.Builder itemBuilder = new MediaItem.Builder()
            .setMediaId(id)
            .setUri(movie.optString("stream"));
        if (movie.optBoolean("hls", false)) itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
        else if (movie.optBoolean("dash", false)) itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD);
        if (externalSubs != null && !externalSubs.isEmpty()) {
            List<MediaItem.SubtitleConfiguration> configs = new ArrayList<>();
            for (StreamSniffer.SubtitleTrack sub : externalSubs) {
                if (sub == null || sub.url == null || sub.url.isEmpty()) continue;
                configs.add(new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    .setMimeType(sub.mimeType)
                    .setLanguage(sub.language)
                    .setLabel(sub.label)
                    .build());
            }
            if (!configs.isEmpty()) itemBuilder.setSubtitleConfigurations(configs);
        }
        engine.setMediaItem(itemBuilder.build(), resume);
        if (initialNotice != null && !initialNotice.isEmpty()) {
            reportedAudioNotice = true;
            showNotice(initialNotice, 8000L);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private boolean wantsSpecificLanguage() {
        return !"Original".equalsIgnoreCase(preferredLanguage);
    }

    boolean isNextCountdownActive() {
        return nextCountdownActive;
    }

    boolean cancelNextCountdown() {
        if (!nextCountdownActive) return false;
        nextCountdownActive = false;
        nextCountdownCancelled = true;
        removeCallbacks(nextCountdownStep);
        nextCard.setVisibility(GONE);
        return true;
    }

    void triggerNextNow() {
        if (!nextCountdownActive) return;
        nextCountdownActive = false;
        removeCallbacks(nextCountdownStep);
        nextCard.setVisibility(GONE);
        activity.playNextEpisodeFromPlayer(this);
    }

    private void startNextEpisodeCountdown(int seconds) {
        if (nextEpisodeLabel.isEmpty() || nextCountdownCancelled) return;
        nextCountdownActive = true;
        nextCountdownRemainingSec = seconds;
        nextCard.setVisibility(VISIBLE);
        nextCard.bringToFront();
        removeCallbacks(nextCountdownStep);
        post(nextCountdownStep);
    }

    void showNotice(String message, long durationMs) {
        if (message == null || message.isEmpty()) return;
        removeCallbacks(hideBanner);
        banner.animate().cancel();
        banner.setText(message);
        banner.setAlpha(1f);
        banner.setVisibility(VISIBLE);
        banner.bringToFront();
        postDelayed(hideBanner, durationMs);
        Log.i(TAG, "Notice: " + message);
    }

    void setSources(JSONArray labels, int activeIndex) {
        try {
            state.put("sources", labels).put("sourcesIndex", activeIndex);
            refresh();
        } catch (JSONException ignored) {}
    }

    long currentPositionMs() {
        return Math.max(0L, engine.getCurrentPosition());
    }

    long durationMs() {
        return Math.max(0L, engine.getDuration());
    }

    boolean hasRenderedFirstFrame() {
        return rendered;
    }

    int lastErrorCode() {
        return lastErrorCode;
    }

    void start() {
        engine.prepare();
        engine.play();
        post(tick);
    }

    void pause() {
        engine.pause();
        save(false);
    }

    private void save(boolean finished) {
        if (!rendered || engine.getDuration() <= 0) return;
        long position = engine.getCurrentPosition();
        long duration = engine.getDuration();
        lastSaved = position;
        boolean completed = position >= duration - 15000L || (duration > 0 && position * 100L / duration >= 95L);
        long seconds = position < 5000L || completed ? 0L : position / 1000L;
        activity.savePosition(id, seconds, duration / 1000L, completed, finished);
    }

    void release() {
        save(true);
        removeCallbacks(timeout);
        removeCallbacks(tick);
        removeCallbacks(hideBanner);
        removeCallbacks(nextCountdownStep);
        engine.removeListener(this);
        engine.release();
    }

    @Override public void onPlayerError(PlaybackException error) {
        lastErrorCode = error.errorCode;
        Log.w(TAG, "Telemetry attempt=" + attemptId + " failureStage=exo_" + error.getErrorCodeName()
            + " posMs=" + engine.getCurrentPosition());
        post(() -> activity.nativeError(this, error.errorCode));
    }

    @Override public void onPlaybackStateChanged(int s) {
        removeCallbacks(timeout);
        boolean buffering = s == Player.STATE_BUFFERING;
        loading.setVisibility(buffering ? VISIBLE : GONE);
        if (buffering) postDelayed(timeout, rendered ? 25000L : 14000L);
        if (s == Player.STATE_ENDED) {
            save(false);
            refresh();
            if (!nextEpisodeLabel.isEmpty() && !nextCountdownCancelled) {
                startNextEpisodeCountdown(6);
            } else {
                controls.ended();
            }
        }
    }

    @Override public void onCues(CueGroup group) {
        StringBuilder lines = new StringBuilder();
        for (Cue cue : group.cues) {
            if (cue.text == null) continue;
            if (lines.length() > 0) lines.append('\n');
            lines.append(cue.text);
        }
        subtitles.setText(lines);
        subtitles.setVisibility(lines.length() == 0 ? GONE : VISIBLE);
    }

    private static final class Choice {
        final Tracks.Group group;
        final int index;
        final String label;
        Choice(Tracks.Group group, int index, String label) {
            this.group = group;
            this.index = index;
            this.label = label;
        }
        Format format() { return group.getTrackFormat(index); }
    }

    private static String qualityTagFor(int w, int h) {
        int eff = StreamSniffer.effectiveHeight(w, h);
        if (eff >= 2000) return "4K";
        if (eff >= 1400) return "1440p";
        if (eff >= 1000) return "1080p";
        if (eff >= 700) return "720p";
        return eff > 0 ? (eff + "p") : "";
    }

    /** Returns canonical language if ExoPlayer Format carries trustworthy evidence; null for und/blank/Original/Default. */
    private static String verifiedFormatLanguage(Format f) {
        if (f == null) return null;
        String byLang = StreamSniffer.canonicalLanguage(f.language);
        if (byLang != null) return byLang;
        return StreamSniffer.canonicalLanguage(f.label);
    }

    private static String audioDisplayName(Format f, int ordinal) {
        String verified = verifiedFormatLanguage(f);
        if (verified != null) return verified;
        String label = f != null ? f.label : null;
        if (label != null && !label.trim().isEmpty()
                && !"und".equalsIgnoreCase(label.trim())
                && !"original".equalsIgnoreCase(label.trim())
                && !"default".equalsIgnoreCase(label.trim())) {
            return label.trim();
        }
        return "Audio unverified (Track " + ordinal + ")";
    }

    private int addTracks(Tracks tracks, int type, String key) throws JSONException {
        List<Choice> options = new ArrayList<>();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                Format f = group.getTrackFormat(i);
                String label;
                if (type == C.TRACK_TYPE_VIDEO) {
                    if (f.height <= 0 && f.width <= 0) continue;
                    String qTag = qualityTagFor(f.width, f.height);
                    label = (!qTag.isEmpty() ? qTag + "  (" : "") + f.width + "x" + f.height + (!qTag.isEmpty() ? ")" : "");
                } else if (type == C.TRACK_TYPE_AUDIO) {
                    label = audioDisplayName(f, options.size() + 1);
                    if (f.channelCount > 0) label += "  " + f.channelCount + "ch";
                } else {
                    label = f.label;
                    if (label == null || label.isEmpty()) {
                        String canonSub = StreamSniffer.canonicalLanguage(f.language);
                        label = canonSub != null ? canonSub : (f.language == null || "und".equalsIgnoreCase(f.language)
                            ? "Track " + (options.size() + 1)
                            : Locale.forLanguageTag(f.language).getDisplayName(Locale.ENGLISH));
                    }
                }
                int duplicate = -1;
                for (int j = 0; j < options.size(); j++) {
                    if (options.get(j).label.equals(label)) duplicate = j;
                }
                Choice item = new Choice(group, i, label);
                if (duplicate < 0) options.add(item);
                else if (group.isTrackSelected(i)) options.set(duplicate, item);
            }
        }
        if (type == C.TRACK_TYPE_VIDEO) {
            options.sort((a, b) -> {
                Format fa = a.format(), fb = b.format();
                int ea = StreamSniffer.effectiveHeight(fa.width, fa.height);
                int eb = StreamSniffer.effectiveHeight(fb.width, fb.height);
                if (eb != ea) return Integer.compare(eb, ea);
                long pa = (long) fa.width * fa.height, pb = (long) fb.width * fb.height;
                if (pb != pa) return Long.compare(pb, pa);
                return Integer.compare(fb.bitrate, fa.bitrate);
            });
        }
        JSONArray labels = new JSONArray();
        int selected = -1;
        if (!options.isEmpty() && type != C.TRACK_TYPE_AUDIO) {
            labels.put(type == C.TRACK_TYPE_VIDEO ? "Best (Auto)" : "Off");
            selected = 0;
        }
        boolean auto = type == C.TRACK_TYPE_VIDEO && engine.getTrackSelectionParameters().overrides.values()
            .stream().noneMatch(o -> o.getType() == C.TRACK_TYPE_VIDEO);
        if (type == C.TRACK_TYPE_AUDIO) {
            activeAudioLabel = "";
            activeAudioUnverified = false;
        }
        for (Choice item : options) {
            if (!auto && item.group.isTrackSelected(item.index)) selected = labels.length();
            if (type == C.TRACK_TYPE_AUDIO && item.group.isTrackSelected(item.index)) {
                String verified = verifiedFormatLanguage(item.format());
                if (verified != null) {
                    activeAudioLabel = verified;
                    activeAudioUnverified = false;
                } else {
                    activeAudioLabel = "Audio unverified";
                    activeAudioUnverified = true;
                }
            }
            labels.put(item.label);
        }
        choices.addAll(options);
        state.put(key, labels).put(key + "Index", selected);
        return options.size();
    }

    @Override public void onTracksChanged(Tracks tracks) {
        choices.clear();
        try {
            int audioCount = addTracks(tracks, C.TRACK_TYPE_AUDIO, "audio");
            addTracks(tracks, C.TRACK_TYPE_TEXT, "subs");
            addTracks(tracks, C.TRACK_TYPE_VIDEO, "quality");

            // Detect devices missing Dolby/DTS decoders (container has audio groups, yet 0 are device-supported)
            if (audioCount == 0 && !unsupportedAudioFailoverSent) {
                String unsupportedMime = null;
                for (Tracks.Group g : tracks.getGroups()) {
                    if (g.getType() == C.TRACK_TYPE_AUDIO && g.length > 0) {
                        unsupportedMime = g.getTrackFormat(0).sampleMimeType;
                        break;
                    }
                }
                if (unsupportedMime != null) {
                    unsupportedAudioFailoverSent = true;
                    Log.w(TAG, "Audio tracks present but unsupported on device (" + unsupportedMime + "); requesting failover");
                    if (activity.nativeUnsupportedAudioCodec(this, unsupportedMime)) {
                        return;
                    }
                    showNotice("Audio codec unsupported on this device (" + unsupportedMime + ") · Down → Sources", 8000L);
                }
            }

            // Respect user's explicit manual audio override on all subsequent track updates
            if (audioCount > 0 && !manualAudioOverride) {
                if (!savedManualAudio.isEmpty()) {
                    int manualIdx = findTrackIndex(C.TRACK_TYPE_AUDIO, savedManualAudio);
                    if (manualIdx >= 0) {
                        manualAudioOverride = true;
                        appliedAutoAudio = true;
                        select(C.TRACK_TYPE_AUDIO, manualIdx, false);
                        return;
                    }
                }
                if (!appliedAutoAudio) {
                    if (wantsSpecificLanguage()) {
                        int audioIdx = findTrackIndex(C.TRACK_TYPE_AUDIO, preferredLanguage);
                        if (audioIdx >= 0) {
                            appliedAutoAudio = true;
                            Log.i(TAG, "Confirmed preferred audio track #" + audioIdx + " (" + preferredLanguage + ")");
                            select(C.TRACK_TYPE_AUDIO, audioIdx, false);
                            return;
                        }
                        if (!originalLanguage.isEmpty()) {
                            int origIdx = findTrackIndex(C.TRACK_TYPE_AUDIO, originalLanguage);
                            if (origIdx >= 0) {
                                appliedAutoAudio = true;
                                select(C.TRACK_TYPE_AUDIO, origIdx, false);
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
                                    showNotice(preferredLanguage + " audio unverified · Down → Audio / Sources", 8000L);
                                }
                            } else if (!activeAudioLabel.isEmpty()
                                    && !StreamSniffer.matchesLanguage(activeAudioLabel, preferredLanguage)) {
                                showNotice(preferredLanguage + " audio unavailable · Playing " + activeAudioLabel, 8000L);
                            }
                        }
                    } else if (!originalLanguage.isEmpty()) {
                        int origIdx = findTrackIndex(C.TRACK_TYPE_AUDIO, originalLanguage);
                        if (origIdx >= 0) {
                            appliedAutoAudio = true;
                            Log.i(TAG, "Confirmed original audio track #" + origIdx + " (" + originalLanguage + ")");
                            select(C.TRACK_TYPE_AUDIO, origIdx, false);
                            return;
                        }
                        if (!reportedAudioNotice && activeAudioUnverified
                                && expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                            reportedAudioNotice = true;
                            showNotice("Audio unverified · Down → Audio or Sources to verify", 7000L);
                        }
                    } else if (!reportedAudioNotice && activeAudioUnverified
                            && expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                        reportedAudioNotice = true;
                        showNotice("Audio unverified · Down → Audio or Sources", 6500L);
                    }
                }
            }
            refresh();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private int findTrackIndex(int type, String language) {
        if (language == null || language.isEmpty()) return -1;
        int idx = 0;
        for (Choice choice : choices) {
            if (choice.group.getType() != type) continue;
            Format f = choice.format();
            if (StreamSniffer.matchesLanguage(choice.label, language)
                    || StreamSniffer.matchesLanguage(f.language, language)
                    || StreamSniffer.matchesLanguage(f.label, language)) {
                return idx;
            }
            idx++;
        }
        return -1;
    }

    private void select(int type, int index, boolean isManualUserChoice) {
        TrackSelectionParameters.Builder builder = engine.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, index < 0 && type == C.TRACK_TYPE_TEXT);
        Choice picked = null;
        if (index >= 0) {
            int cur = index;
            for (Choice choice : choices) {
                if (choice.group.getType() != type || cur-- != 0) continue;
                picked = choice;
                builder.setOverrideForType(new TrackSelectionOverride(choice.group.getMediaTrackGroup(), choice.index));
                break;
            }
        }
        if (isManualUserChoice && type == C.TRACK_TYPE_AUDIO && picked != null) {
            manualAudioOverride = true;
            String verified = verifiedFormatLanguage(picked.format());
            String persist = verified != null ? verified : picked.label;
            activity.onManualAudioSelected(canonicalTitleId, persist);
        }
        engine.setTrackSelectionParameters(builder.build());
        onTracksChanged(engine.getCurrentTracks());
    }

    void control(String command) {
        String[] parts = command.split(":", 2);
        int index = parts.length == 2 ? Integer.parseInt(parts[1]) : 0;
        switch (parts[0]) {
            case "toggle":
                if (nextCountdownActive) { triggerNextNow(); return; }
                if (engine.getPlayWhenReady() && engine.getPlaybackState() != Player.STATE_ENDED) { pause(); break; }
            case "play":
                if (engine.getPlaybackState() == Player.STATE_ENDED) engine.seekTo(0);
                engine.play();
                break;
            case "pause":
                pause();
                break;
            case "seek":
                engine.seekTo(index * 1000L);
                break;
            case "forward":
                engine.seekForward();
                break;
            case "rewind":
                engine.seekBack();
                break;
            case "audio":
                select(C.TRACK_TYPE_AUDIO, index, true);
                break;
            case "subs":
                select(C.TRACK_TYPE_TEXT, index - 1, true);
                break;
            case "quality":
                select(C.TRACK_TYPE_VIDEO, index - 1, true);
                break;
            case "speed":
                speed = index;
                engine.setPlaybackSpeed(SPEEDS[index]);
                break;
            case "fit":
                fit = index;
                onVideoSizeChanged(engine.getVideoSize());
                break;
            case "sources":
                activity.selectSource(index);
                return;
        }
        refresh();
    }

    private void refresh() {
        try {
            VideoSize vs = engine.getVideoSize();
            String qTag = qualityTagFor(vs.width, vs.height);
            state.put("duration", Math.max(0, engine.getDuration() / 1000))
                .put("time", engine.getCurrentPosition() / 1000)
                .put("width", vs.width)
                .put("height", vs.height)
                .put("qualityTag", qTag)
                .put("activeAudio", activeAudioLabel)
                .put("speedIndex", speed)
                .put("fitIndex", fit)
                .put("ended", engine.getPlaybackState() == Player.STATE_ENDED)
                .put("paused", !engine.getPlayWhenReady() || engine.getPlaybackState() == Player.STATE_ENDED);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        controls.update(state);
        int bottom = controls.active() ? controls.panelHeight() : getHeight() / 12;
        subtitles.setTranslationY(-bottom);
    }

    @Override public void onIsPlayingChanged(boolean playing) {
        setKeepScreenOn(playing);
    }

    @Override public void onRenderedFirstFrame() {
        rendered = true;
        firstFramePositionMs = Math.max(0L, engine.getCurrentPosition());
        firstFrameElapsedMs = SystemClock.uptimeMillis();
        long ffMs = playPressedElapsedMs > 0 ? (firstFrameElapsedMs - playPressedElapsedMs) : 0L;
        long beMs = (playPressedElapsedMs > 0 && backendPickedElapsedMs >= playPressedElapsedMs)
            ? (backendPickedElapsedMs - playPressedElapsedMs) : 0L;
        VideoSize vs = engine.getVideoSize();
        Log.i(TAG, "Telemetry attempt=" + attemptId + " warm=" + warmStart
            + " backendMs=" + beMs + " firstFrameMs=" + ffMs
            + " video=" + vs.width + "x" + vs.height + " (" + qualityTagFor(vs.width, vs.height) + ")"
            + " audio=" + activeAudioLabel);
    }

    @Override public void onVideoSizeChanged(VideoSize size) {
        if (size.height == 0 || size.width == 0 || getWidth() == 0 || getHeight() == 0) return;
        float ratio = size.width * size.pixelWidthHeightRatio / size.height;
        int scaled = Math.round(getHeight() * ratio);
        int width = fit == 1 ? Math.max(getWidth(), scaled) : Math.min(getWidth(), scaled);
        video.setLayoutParams(fit == 2 ? new LayoutParams(-1, -1)
            : new LayoutParams(width, Math.round(width / ratio), Gravity.CENTER));
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        onVideoSizeChanged(engine.getVideoSize());
    }
}
