package com.freedooom.tv;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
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
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultAllocator;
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
    private boolean undecodableAudioFailoverSent;
    private boolean healthyConfirmed;
    private boolean rendered;
    private final boolean strictPlayback;
    private String requiredLanguage;
    private String selectedLanguage;
    private boolean manualVideoOverride;
    private boolean authorized, rejected, released;
    private boolean playRequested = true;
    private long firstFramePositionMs = -1L;
    private long firstFrameElapsedMs = -1L;
    private long lastHealthyTickPosMs = -1L;
    private long healthyPlayingMs = 0L;
    private int lastErrorCode = 0;
    private String activeAudioLabel = "";
    private boolean activeAudioUnverified;
    private int fit, speed = 1;
    private long lastSaved = -1;

    private boolean nextCountdownCancelled;
    private boolean nextCountdownActive;
    private boolean nextPrefetchSent;
    private int nextCountdownRemainingSec = -1;
    private long rebufferWindowStartMs = 0L;
    private long rebufferEnterMs = 0L;
    private long rebufferWindowTotalMs = 0L;
    private int rebufferWindowCount = 0;
    private boolean seekInProgress;
    private boolean userAdjustedPlayback;
    private final long savedResumeMs;
    private long seekStartedElapsedMs = 0L;
    private long seekFromSec = 0L;
    private long seekTargetSec = 0L;
    private long totalDroppedFrames = 0L;
    private String videoDecoderName = "";
    private String audioDecoderName = "";
    private volatile double lastParallelMbps = 0.0;
    private volatile int lastParallelWorkers = 0;
    private WifiManager.WifiLock wifiLock;

    private final MainActivity activity;
    private final PlayerControls controls;
    private final ExoPlayer engine;
    private final SurfaceView video;
    private final ProgressBar loading;
    private final TextView subtitles;
    private final TextView banner;
    private final TextView nextCard;
    private final TextView nextCancel;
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
                nextCancel.setVisibility(GONE);
                activity.playNextEpisodeFromPlayer(NativePlayer.this);
                return;
            }
            nextCard.setText("Up next  ·  " + nextEpisodeLabel + "\nPlaying in "
                + nextCountdownRemainingSec + "s  ·  Tap to play now");
            nextCountdownRemainingSec--;
            postDelayed(this, 1000L);
        }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            long pos = engine.getCurrentPosition();
            long dur = engine.getDuration();
            if (hasRenderedFirstFrame() && !healthyConfirmed && engine.isPlaying() && firstFramePositionMs >= 0L) {
                long delta = lastHealthyTickPosMs >= 0L ? (pos - lastHealthyTickPosMs) : 0L;
                lastHealthyTickPosMs = pos;
                if (delta > 0L && delta <= 2500L) healthyPlayingMs += delta;
                long wall = SystemClock.uptimeMillis() - firstFrameElapsedMs;
                if (healthyPlayingMs >= HEALTHY_ADVANCE_MS || (healthyPlayingMs >= 3500L && wall >= HEALTHY_ADVANCE_MS)) {
                    healthyConfirmed = true;
                    long totalMs = playPressedElapsedMs > 0 ? (SystemClock.uptimeMillis() - playPressedElapsedMs) : 0L;
                    Runtime rt = Runtime.getRuntime();
                    long heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
                    long heapMaxMb = rt.maxMemory() / (1024L * 1024L);
                    Log.i(TAG, "Telemetry attempt=" + attemptId + " healthy5sMs=" + totalMs
                        + " warm=" + warmStart + " audio=" + activeAudioLabel
                        + " vdec=" + videoDecoderName + " adec=" + audioDecoderName
                        + " dropped=" + totalDroppedFrames
                        + " cdnMbps=" + String.format(Locale.ROOT, "%.1f", lastParallelMbps)
                        + " workers=" + lastParallelWorkers
                        + " heap=" + heapUsedMb + "/" + heapMaxMb + "MB");
                    VideoSize shown = engine.getVideoSize();
                    ActivityLog.event("playing", null, "ms", totalMs, "warm", warmStart, "audio", activeAudioLabel,
                        "video", shown.width + "x" + shown.height, "videoDecoder", videoDecoderName,
                        "audioDecoder", audioDecoderName, "dropped", totalDroppedFrames,
                        "mbps", Math.round(lastParallelMbps * 10.0) / 10.0, "heapMb", heapUsedMb, "heapMaxMb", heapMaxMb);
                    post(() -> activity.onPlaybackHealthy(NativePlayer.this));
                }
            }
            if (seekInProgress && engine.getPlaybackState() == Player.STATE_READY && engine.isPlaying()
                    && seekStartedElapsedMs > 0L && (SystemClock.uptimeMillis() - seekStartedElapsedMs) >= 120L) {
                long seekMs = SystemClock.uptimeMillis() - seekStartedElapsedMs;
                long landedSec = Math.max(0L, engine.getCurrentPosition() / 1000L);
                Log.i(TAG, "Seek ready (buffered): from=" + seekFromSec + "s to=" + seekTargetSec
                    + "s landed=" + landedSec + "s readyMs=" + seekMs
                    + " cdnMbps=" + String.format(Locale.ROOT, "%.1f", lastParallelMbps)
                    + " workers=" + lastParallelWorkers + " dropped=" + totalDroppedFrames);
                seekInProgress = false;
                seekStartedElapsedMs = 0L;
            }
            if (engine.isPlaying() && Math.abs(pos - lastSaved) >= 10000L) save(false);
            if (!nextEpisodeLabel.isEmpty() && !nextPrefetchSent && hasRenderedFirstFrame() && dur > 60000L
                    && (pos >= dur - 90000L || pos * 100L / dur >= 80L)) {
                nextPrefetchSent = true;
                activity.prefetchNextEpisodeIfReady(NativePlayer.this);
            }
            if (!nextEpisodeLabel.isEmpty() && !nextCountdownCancelled && !nextCountdownActive
                    && hasRenderedFirstFrame() && dur > 60000L && pos >= dur - 11000L) {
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
        // A newly requested language supersedes the last manual track for this title.
        this.strictPlayback = movie.optBoolean("strictPlayback", false);
        this.requiredLanguage = StreamSniffer.wantedLanguage(this.preferredLanguage, this.originalLanguage);
        this.savedManualAudio = requiredLanguage.isEmpty() && savedManualAudio != null ? savedManualAudio : "";
        this.savedResumeMs = resume;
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
        timeout = () -> {
            Log.w(TAG, "Buffering timeout · not ready after " + (seekInProgress ? 18 : 10) + "s (cdnMbps="
                + String.format(Locale.ROOT, "%.1f", lastParallelMbps) + ", workers=" + lastParallelWorkers + ")");
            reportProblem("Buffering timeout", null);
            activity.nativeError(this, 0);
        };
        setBackgroundColor(0xff000000);
        video = new SurfaceView(activity);
        addView(video);

        subtitles = new TextView(activity);
        subtitles.setTextColor(0xffffffff);
        subtitles.setTypeface(TvUi.semi(activity));
        GradientDrawable subBg = new GradientDrawable();
        subBg.setColor(0xc4000000);
        subBg.setCornerRadius(dp(6));
        subtitles.setBackground(subBg);
        subtitles.setTextSize(18);
        subtitles.setShadowLayer(dp(2), 0, dp(1), 0xcc000000);
        subtitles.setGravity(Gravity.CENTER);
        subtitles.setPadding(dp(14), dp(6), dp(14), dp(6));
        subtitles.setVisibility(GONE);
        addView(subtitles, new LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM));

        banner = new TextView(activity);
        banner.setTextColor(0xffffffff);
        banner.setTextSize(15);
        banner.setTypeface(TvUi.semi(activity));
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(22), dp(11), dp(22), dp(11));
        GradientDrawable bannerBg = new GradientDrawable();
        bannerBg.setColor(0xeb161616);
        bannerBg.setStroke(Math.max(1, dp(1)), 0x26ffffff);
        bannerBg.setCornerRadius(dp(99));
        banner.setBackground(bannerBg);
        banner.setVisibility(GONE);
        LayoutParams bannerLp = new LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        bannerLp.topMargin = dp(72);
        addView(banner, bannerLp);
        hideBanner = () -> {
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
                banner.setVisibility(GONE);
                return;
            }
            banner.animate().alpha(0f).setDuration(220).setInterpolator(TvUi.EASE)
                .withEndAction(() -> banner.setVisibility(GONE)).start();
        };

        nextCard = new TextView(activity);
        nextCard.setTextColor(TvUi.INK_DARK);
        nextCard.setTextSize(15);
        nextCard.setTypeface(TvUi.semi(activity));
        nextCard.setGravity(Gravity.CENTER);
        nextCard.setPadding(dp(22), dp(12), dp(22), dp(12));
        GradientDrawable nextBg = new GradientDrawable();
        nextBg.setColor(0xffffffff);
        nextBg.setCornerRadius(dp(99));
        nextCard.setBackground(nextBg);
        nextCard.setVisibility(GONE);
        nextCard.setMaxWidth(dp(360));
        nextCard.setLineSpacing(0, 1.15f);
        nextCard.setClickable(true);
        nextCard.setOnClickListener(v -> triggerNextNow());
        LayoutParams nextLp = new LayoutParams(-2, -2, Gravity.END | Gravity.BOTTOM);
        nextLp.rightMargin = dp(28);
        nextLp.bottomMargin = dp(120);
        addView(nextCard, nextLp);
        nextCancel = TvUi.pill(activity, "Cancel", false);
        nextCancel.setVisibility(GONE);
        nextCancel.setOnClickListener(v -> cancelNextCountdown());
        LayoutParams cancelLp = new LayoutParams(-2, dp(44), Gravity.END | Gravity.BOTTOM);
        cancelLp.rightMargin = dp(28);
        cancelLp.bottomMargin = dp(66);
        addView(nextCancel, cancelLp);

        loading = new ProgressBar(activity);
        loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(TvUi.PLAYED));
        loading.setContentDescription("Loading " + movie.optString("name"));
        addView(loading, new LayoutParams(-2, -2, Gravity.CENTER));

        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(7000)
            .setReadTimeoutMs(12000);
        if (headers != null && !headers.isEmpty()) {
            String ua = headers.get("User-Agent");
            if (ua != null && !ua.isEmpty()) http.setUserAgent(ua);
            http.setDefaultRequestProperties(headers);
        }

        // Size 4K buffer & parallel range pool to TV RAM (2 GB Sony BRAVIA w/ largeHeap=174 MB: 48 MB Exo + <=10.5 MB Range)
        long totalRamMb = detectTotalRamMb(activity);
        boolean constrainedRam = totalRamMb > 0 && totalRamMb <= 2600L;
        int targetBufferBytes = constrainedRam ? (48 * 1024 * 1024) : (80 * 1024 * 1024);
        int minBufferMs = constrainedRam ? 12000 : 18000;
        int maxBufferMs = constrainedRam ? 30000 : 50000;
        int parallelWorkers = ParallelRangeFetcher.SLOW_CDN_WORKERS;

        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
            .setAllocator(new DefaultAllocator(true, 64 * 1024))
            .setBufferDurationsMs(minBufferMs, maxBufferMs, 900, 1800)
            .setTargetBufferBytes(targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(1500, false)
            .build();
        // Force PCM AudioSink so TVs use their hardware Dolby MediaCodec (OMX.realtek.audio.dolby.eac3.decoder)
        // instead of buggy Realtek speaker non-tunnel offload (rtk_audio_offload 1s underruns).
        DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(activity) {
            @Override protected AudioSink buildAudioSink(
                    Context context, boolean enableFloatOutput, boolean enableAudioTrackPlaybackParams) {
                return new DefaultAudioSink.Builder(context)
                    .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(false)
                    .build();
            }
        }
            .setEnableDecoderFallback(true)
            .forceEnableMediaCodecAsynchronousQueueing();
        boolean streamSeekable = movie.optBoolean("seekable", true);
        DefaultExtractorsFactory extractors = new DefaultExtractorsFactory();
        if (!streamSeekable) {
            extractors.setMatroskaExtractorFlags(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES);
        }
        DataSource.Factory accelerated = new ParallelRangeDataSource.Factory(
            http, headers, parallelWorkers, (mbps, workers, parallel) -> {
                lastParallelMbps = mbps;
                lastParallelWorkers = parallel ? workers : 1;
            });
        engine = new ExoPlayer.Builder(activity, renderersFactory)
            .setLoadControl(loadControl)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setHandleAudioBecomingNoisy(true)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .setMediaSourceFactory(new DefaultMediaSourceFactory(new StripPrefixDataSource.Factory(accelerated), extractors))
            .build();
        acquireWifiLock(activity);
        engine.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onAudioInputFormatChanged(EventTime time, Format format, DecoderReuseEvaluation reuse) {
                checkInputSoon();
                Log.i(TAG, "Audio input lang=" + format.language + " label=" + format.label
                    + " mime=" + format.sampleMimeType + " ch=" + format.channelCount);
            }
            @Override public void onVideoInputFormatChanged(EventTime time, Format format, DecoderReuseEvaluation reuse) {
                checkInputSoon();
                Log.i(TAG, "Video input " + format.width + "x" + format.height
                    + " mime=" + format.sampleMimeType + " bitrate=" + format.bitrate);
            }
            @Override public void onVideoDecoderInitialized(EventTime time, String decoderName, long initTs, long initDurMs) {
                videoDecoderName = decoderName != null ? decoderName : "";
                Log.i(TAG, "Video HW decoder=" + videoDecoderName + " initMs=" + initDurMs);
            }
            @Override public void onAudioDecoderInitialized(EventTime time, String decoderName, long initTs, long initDurMs) {
                audioDecoderName = decoderName != null ? decoderName : "";
                Log.i(TAG, "Audio HW decoder=" + audioDecoderName + " initMs=" + initDurMs);
            }
            @Override public void onDroppedVideoFrames(EventTime time, int droppedFrames, long elapsedMs) {
                totalDroppedFrames += droppedFrames;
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
        engine.setMediaItem(itemBuilder.build(), streamSeekable ? resume : 0L);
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
        nextCancel.setVisibility(GONE);
        return true;
    }

    void triggerNextNow() {
        if (!nextCountdownActive) return;
        nextCountdownActive = false;
        removeCallbacks(nextCountdownStep);
        nextCard.setVisibility(GONE);
        nextCancel.setVisibility(GONE);
        activity.playNextEpisodeFromPlayer(this);
    }

    private void startNextEpisodeCountdown(int seconds) {
        if (nextEpisodeLabel.isEmpty() || nextCountdownCancelled) return;
        nextCountdownActive = true;
        nextCountdownRemainingSec = seconds;
        nextCard.setVisibility(VISIBLE);
        nextCard.bringToFront();
        nextCancel.setVisibility(VISIBLE);
        nextCancel.bringToFront();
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

    void setSources(JSONArray labels, int activeIndex, String languages) {
        try {
            state.put("sources", labels).put("sourcesIndex", activeIndex).put("sourceLanguages", languages);
            refresh();
        } catch (JSONException ignored) {}
    }

    boolean isPlaying() {
        return engine.isPlaying();
    }

    /** Video aspect for picture-in-picture, clamped to the range Android accepts. */
    android.util.Rational pipAspect() {
        VideoSize v = engine.getVideoSize();
        if (v.width <= 0 || v.height <= 0) return new android.util.Rational(16, 9);
        float r = v.width * v.pixelWidthHeightRatio / v.height;
        r = Math.max(1f / 2.38f, Math.min(2.38f, r));
        return new android.util.Rational(Math.round(r * 1000), 1000);
    }

    void setPictureInPicture(boolean pip) {
        subtitles.setTextSize(pip ? 11 : 18);
        subtitles.setPadding(dp(pip ? 6 : 14), dp(pip ? 2 : 6), dp(pip ? 6 : 14), dp(pip ? 2 : 6));
        if (pip) {
            banner.setVisibility(GONE);
            nextCancel.setVisibility(GONE);
        } else if (nextCountdownActive) {
            nextCancel.setVisibility(VISIBLE);
        }
        loading.setScaleX(pip ? .6f : 1f);
        loading.setScaleY(pip ? .6f : 1f);
    }

    long currentPositionMs() {
        return Math.max(0L, engine.getCurrentPosition());
    }

    long durationMs() {
        return Math.max(0L, engine.getDuration());
    }

    boolean hasRenderedFirstFrame() {
        return rendered && (!strictPlayback || authorized);
    }

    boolean canUpgrade() {
        return !userAdjustedPlayback && !manualAudioOverride && !seekInProgress && !controls.choosing()
            && engine.getPlayWhenReady() && engine.getPlaybackState() != Player.STATE_ENDED
            && (!rendered || SystemClock.uptimeMillis() - firstFrameElapsedMs <= 30000L);
    }

    StreamSniffer.StreamInfo observedSource(StreamSniffer.StreamInfo listed) {
        VideoSize size = engine.getVideoSize();
        return listed.withPlayback(size.width, size.height, isSeekable());
    }

    boolean isSeekable() {
        return engine.isCurrentMediaItemSeekable();
    }

    int lastErrorCode() {
        return lastErrorCode;
    }

    // Prepare paused. Media3 can initially select the default dub, even after a
    // language preference was supplied. Require the decoder input and timeline.
    private final Runnable validateInput = () -> validatePlayback(false);
    private final Runnable rejectInvalidInput = () -> validatePlayback(true);
    private boolean validationPending;

    private void checkInputSoon() {
        if (!strictPlayback || released || rejected) return;
        removeCallbacks(validateInput);
        post(validateInput);
    }

    @Override public void onEvents(Player player, Player.Events events) {
        if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_TRACKS_CHANGED,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_VIDEO_SIZE_CHANGED)) checkInputSoon();
    }

    private void holdPlayback() {
        authorized = false;
        engine.pause();
        engine.setVolume(0f);
    }

    private void validatePlayback(boolean finalCheck) {
        if (released || rejected || !strictPlayback) return;
        if (finalCheck) validationPending = false;
        if (engine.getPlaybackState() != Player.STATE_READY) return;
        Format audio = engine.getAudioFormat();
        Format picture = engine.getVideoFormat();
        String actual = verifiedFormatLanguage(audio);
        VideoSize size = engine.getVideoSize();
        String reason = audio == null ? "No playable audio track" : StreamSniffer.selectedPlaybackFailure(
            requiredLanguage, selectedLanguage, actual, picture == null ? 0 : picture.width,
            picture == null ? 0 : picture.height, size.width, size.height, engine.isCurrentMediaItemSeekable());
        if (reason == null) {
            removeCallbacks(rejectInvalidInput);
            validationPending = false;
            if (!authorized) {
                authorized = true;
                engine.setVolume(1f);
                if (playRequested) engine.play();
            }
            return;
        }
        holdPlayback();
        if (!finalCheck) {
            // Track selection, decoder format and timeline events can arrive separately.
            if (!validationPending) {
                validationPending = true;
                postDelayed(rejectInvalidInput, 1000L);
            }
            return;
        }
        rejected = true;
        Log.i(TAG, "Skipping source · " + reason);
        reportProblem("Source rejected: " + reason, null);
        activity.nativeRequirementFailed(this, reason);
    }

    void start() {
        if (strictPlayback) engine.setVolume(0f);
        engine.prepare();
        if (!strictPlayback) engine.play();
        post(tick);
    }

    void pause() {
        playRequested = false;
        engine.pause();
        save(false);
    }

    private void save(boolean finished) {
        if (!hasRenderedFirstFrame() || engine.getDuration() <= 0) return;
        long position = engine.getCurrentPosition();
        long duration = engine.getDuration();
        // A non-seekable fallback starts at zero. Preserve the existing bookmark
        // until playback catches up or another source can resume from it.
        if (!engine.isCurrentMediaItemSeekable() && position < savedResumeMs) return;
        lastSaved = position;
        boolean completed = position >= duration - 15000L || (duration > 0 && position * 100L / duration >= 95L);
        long seconds = position < 5000L || completed ? 0L : position / 1000L;
        ActivityLog.progress(position / 1000L, duration / 1000L, finished);
        activity.savePosition(id, seconds, duration / 1000L, completed, finished);
    }

    void release() {
        released = true;
        removeCallbacks(validateInput);
        removeCallbacks(rejectInvalidInput);
        save(true);
        removeCallbacks(timeout);
        removeCallbacks(tick);
        removeCallbacks(hideBanner);
        removeCallbacks(nextCountdownStep);
        releaseWifiLock();
        engine.removeListener(this);
        engine.release();
    }

    private static long detectTotalRamMb(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return mi.totalMem / (1024L * 1024L);
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    @SuppressWarnings("deprecation")
    private void acquireWifiLock(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                int mode = Build.VERSION.SDK_INT >= 29
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                wifiLock = wm.createWifiLock(mode, "Freedooom:4KPlayback");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private void releaseWifiLock() {
        if (wifiLock != null) {
            try { if (wifiLock.isHeld()) wifiLock.release(); } catch (Throwable ignored) {}
            wifiLock = null;
        }
    }

    @Override public void onPlayerError(PlaybackException error) {
        lastErrorCode = error.errorCode;
        Log.w(TAG, "Telemetry attempt=" + attemptId + " failureStage=exo_" + error.getErrorCodeName()
            + " posMs=" + engine.getCurrentPosition());
        reportProblem(error.getErrorCodeName(), error);
        post(() -> activity.nativeError(this, error.errorCode));
    }

    private void reportProblem(String what, Throwable error) {
        StringBuilder causes = new StringBuilder();
        for (Throwable c = error; c != null && causes.length() < 1500; c = c.getCause()) {
            causes.append(causes.length() == 0 ? "" : " <- ").append(c);
        }
        ActivityLog.problem("error", what, "cause", causes.toString(), "position", currentPositionMs() / 1000L,
            "started", rendered, "seeking", seekInProgress, "mbps", Math.round(lastParallelMbps * 10.0) / 10.0,
            "dropped", totalDroppedFrames, "videoDecoder", videoDecoderName, "audioDecoder", audioDecoderName);
    }

    @Override public void onPlaybackStateChanged(int s) {
        removeCallbacks(timeout);
        boolean buffering = s == Player.STATE_BUFFERING;
        loading.setVisibility(buffering ? VISIBLE : GONE);
        long now = SystemClock.uptimeMillis();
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
            postDelayed(timeout, seekInProgress ? 18000L : 10000L);
        } else {
            if (seekInProgress && s == Player.STATE_READY) {
                long seekMs = seekStartedElapsedMs > 0L ? (now - seekStartedElapsedMs) : 0L;
                long landedSec = Math.max(0L, engine.getCurrentPosition() / 1000L);
                Runtime rt = Runtime.getRuntime();
                long heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
                long heapMaxMb = rt.maxMemory() / (1024L * 1024L);
                Log.i(TAG, "Seek ready: from=" + seekFromSec + "s to=" + seekTargetSec + "s landed=" + landedSec + "s"
                    + " readyMs=" + seekMs
                    + " cdnMbps=" + String.format(Locale.ROOT, "%.1f", lastParallelMbps)
                    + " workers=" + lastParallelWorkers
                    + " dropped=" + totalDroppedFrames
                    + " heap=" + heapUsedMb + "/" + heapMaxMb + "MB");
                seekInProgress = false;
                seekStartedElapsedMs = 0L;
            }
            if (rendered && rebufferEnterMs > 0L) {
                rebufferWindowTotalMs += Math.max(0L, now - rebufferEnterMs);
                rebufferEnterMs = 0L;
                // Sustained mid-playback stutter detector: >=3 rebuffers totaling >=5s inside 35s -> auto-switch fast mirror
                if (rebufferWindowCount >= 3 && rebufferWindowTotalMs >= 5000L) {
                    Log.w(TAG, "Sustained rebuffering detected (" + rebufferWindowCount + "x, "
                        + rebufferWindowTotalMs + "ms in 35s, cdnMbps="
                        + String.format(Locale.ROOT, "%.1f", lastParallelMbps) + ") -> failing over");
                    rebufferWindowCount = 0;
                    rebufferWindowTotalMs = 0L;
                    reportProblem("Kept rebuffering", null);
                    post(() -> activity.nativeError(this, 0));
                    return;
                }
            }
        }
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
        return StreamSniffer.trackLanguage(f.language, f.label);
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
                    if (strictPlayback && !StreamSniffer.meetsVideoMinimum(f.width, f.height)) continue;
                    String qTag = qualityTagFor(f.width, f.height);
                    label = (!qTag.isEmpty() ? qTag + "  (" : "") + f.width + "x" + f.height + (!qTag.isEmpty() ? ")" : "");
                } else if (type == C.TRACK_TYPE_AUDIO) {
                    label = audioDisplayName(f, options.size() + 1);
                    String codec = StreamSniffer.audioCodecName(f.sampleMimeType);
                    if (!codec.isEmpty()) label += "  ·  " + codec;
                    if (f.channelCount > 0) label += "  " + f.channelCount + "ch";
                    if (f.bitrate > 0) label += "  " + f.bitrate / 1000 + " kbps";
                    if (secondaryAudio(f)) label += "  ·  Secondary";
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
                if (duplicate >= 0 && type == C.TRACK_TYPE_AUDIO) {
                    label += "  ·  Track " + (options.size() + 1);
                    duplicate = -1;
                }
                if (duplicate >= 0 && type == C.TRACK_TYPE_VIDEO
                        && f.bitrate > options.get(duplicate).format().bitrate) {
                    options.set(duplicate, new Choice(group, i, label));
                    continue;
                }
                Choice item = new Choice(group, i, label);
                if (duplicate < 0) options.add(item);
                else if (type != C.TRACK_TYPE_VIDEO && group.isTrackSelected(i)) options.set(duplicate, item);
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
        boolean auto = type == C.TRACK_TYPE_VIDEO && (strictPlayback ? !manualVideoOverride : engine.getTrackSelectionParameters().overrides.values()
            .stream().noneMatch(o -> o.getType() == C.TRACK_TYPE_VIDEO));
        if (type == C.TRACK_TYPE_AUDIO) {
            selectedLanguage = null;
            activeAudioLabel = "";
            activeAudioUnverified = false;
        }
        java.util.Set<String> languages = new java.util.LinkedHashSet<>();
        for (Choice item : options) {
            if (type == C.TRACK_TYPE_AUDIO) {
                String lang = verifiedFormatLanguage(item.format());
                if (lang != null) languages.add(lang);
            }
            if (!auto && item.group.isTrackSelected(item.index)) selected = labels.length();
            if (type == C.TRACK_TYPE_AUDIO && item.group.isTrackSelected(item.index)) {
                String verified = verifiedFormatLanguage(item.format());
                if (verified != null) {
                    selectedLanguage = verified;
                    activeAudioLabel = item.label;
                    activeAudioUnverified = false;
                } else {
                    activeAudioLabel = "Audio unverified";
                    activeAudioUnverified = true;
                }
            }
            labels.put(item.label);
        }
        if (type == C.TRACK_TYPE_AUDIO) state.put("currentLanguages", String.join(", ", languages));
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
            if (strictPlayback) {
                chooseBestTracks();
                refresh();
                return;
            }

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
                    reportProblem("No decoder for audio " + unsupportedMime, null);
                    if (activity.nativeUnsupportedAudioCodec(this, unsupportedMime)) {
                        return;
                    }
                    showNotice("Audio codec unsupported on this device (" + unsupportedMime + ") · Try Streams", 8000L);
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
                        // The file has the language, but only in a codec this device cannot decode (English DTS-HD
                        // next to a Hindi E-AC-3 default): move to a copy that plays it instead of playing Hindi.
                        String undecodable = undecodableTrackMime(tracks, preferredLanguage);
                        if (undecodable != null && requestUndecodableAudioFailover(preferredLanguage, undecodable)) return;
                        String missing = undecodable != null
                            ? undecodableAudioNotice(preferredLanguage, undecodable)
                            : preferredLanguage + " audio unavailable";
                        if (!originalLanguage.isEmpty()) {
                            int origIdx = findTrackIndex(C.TRACK_TYPE_AUDIO, originalLanguage);
                            if (origIdx >= 0) {
                                appliedAutoAudio = true;
                                select(C.TRACK_TYPE_AUDIO, origIdx, false);
                                if (!reportedAudioNotice) {
                                    reportedAudioNotice = true;
                                    showNotice(missing + " · Playing " + originalLanguage, 8000L);
                                }
                                return;
                            }
                        }
                        if (!reportedAudioNotice) {
                            reportedAudioNotice = true;
                            if (activeAudioUnverified) {
                                if (expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                                    showNotice(preferredLanguage + " audio unverified · Check Audio or Streams", 8000L);
                                }
                            } else if (!activeAudioLabel.isEmpty()
                                    && !StreamSniffer.matchesLanguage(activeAudioLabel, preferredLanguage)) {
                                showNotice(missing + " · Playing " + activeAudioLabel, 8000L);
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
                        String undecodable = undecodableTrackMime(tracks, originalLanguage);
                        if (undecodable != null) {
                            if (requestUndecodableAudioFailover(originalLanguage, undecodable)) return;
                            if (!reportedAudioNotice && !activeAudioLabel.isEmpty()) {
                                reportedAudioNotice = true;
                                showNotice(undecodableAudioNotice(originalLanguage, undecodable)
                                    + " · Playing " + activeAudioLabel, 8000L);
                            }
                        }
                        if (!reportedAudioNotice && activeAudioUnverified
                                && expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                            reportedAudioNotice = true;
                            showNotice("Audio unverified · Check Audio or Streams", 7000L);
                        }
                    } else if (!reportedAudioNotice && activeAudioUnverified
                            && expectedAudioEvidence != StreamSniffer.AudioEvidence.CONFIRMED) {
                        reportedAudioNotice = true;
                        showNotice("Audio unverified · Check Audio or Streams", 6500L);
                    }
                }
            }
            refresh();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** MIME of an audio track in this language that the device cannot decode (so it never reaches the Audio list), or null. */
    private static String undecodableTrackMime(Tracks tracks, String language) {
        if (language == null || language.isEmpty()) return null;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < group.length; i++) {
                if (group.isTrackSupported(i)) continue;
                Format f = group.getTrackFormat(i);
                if (language.equalsIgnoreCase(verifiedFormatLanguage(f))) {
                    return f.sampleMimeType != null ? f.sampleMimeType : "";
                }
            }
        }
        return null;
    }

    private static String undecodableAudioNotice(String language, String mime) {
        String codec = StreamSniffer.audioCodecName(mime);
        return language + " track is " + (codec.isEmpty() ? "a codec" : codec) + ", not supported on this phone";
    }

    /** Asks once per stream to switch to a source whose audio in this language decodes here. */
    private boolean requestUndecodableAudioFailover(String language, String mime) {
        if (undecodableAudioFailoverSent) return false;
        undecodableAudioFailoverSent = true;
        Log.w(TAG, language + " audio track is " + mime + ", which this device cannot decode; looking for another source");
        reportProblem("No decoder for " + language + " audio " + mime, null);
        return activity.nativeWantedAudioUndecodable(this, language, StreamSniffer.audioCodecName(mime));
    }

    private static boolean secondaryAudio(Format f) {
        String label = f.label == null ? "" : f.label.toLowerCase(Locale.ROOT);
        return (f.roleFlags & (C.ROLE_FLAG_COMMENTARY | C.ROLE_FLAG_DESCRIBES_VIDEO)) != 0
            || label.contains("commentary") || label.contains("audio description");
    }

    private int findTrackIndex(int type, String language) {
        if (language == null || language.isEmpty()) return -1;
        int idx = 0, best = -1;
        long highest = Long.MIN_VALUE;
        for (Choice choice : choices) {
            if (choice.group.getType() != type) continue;
            Format f = choice.format();
            if (language.equalsIgnoreCase(verifiedFormatLanguage(f))) {
                long score = StreamSniffer.audioPreference(f.channelCount, f.bitrate, secondaryAudio(f));
                if (score > highest) {
                    highest = score;
                    best = idx;
                }
            }
            idx++;
        }
        return best;
    }

    private void chooseBestTracks() {
        int audio = findTrackIndex(C.TRACK_TYPE_AUDIO, requiredLanguage);
        TrackSelectionParameters before = engine.getTrackSelectionParameters();
        TrackSelectionParameters.Builder builder = before.buildUpon();
        boolean videoChosen = manualVideoOverride;
        for (Choice choice : choices) {
            int type = choice.group.getType();
            if (type == C.TRACK_TYPE_AUDIO && !manualAudioOverride && audio-- == 0) {
                builder.setOverrideForType(new TrackSelectionOverride(choice.group.getMediaTrackGroup(), choice.index));
            } else if (type == C.TRACK_TYPE_VIDEO && !videoChosen) {
                // Video choices are ordered by resolution, then pixels and bitrate.
                videoChosen = true;
                builder.setOverrideForType(new TrackSelectionOverride(choice.group.getMediaTrackGroup(), choice.index));
            }
        }
        TrackSelectionParameters after = builder.build();
        if (!after.equals(before)) {
            holdPlayback();
            engine.setTrackSelectionParameters(after);
        }
        checkInputSoon();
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
            String verified = verifiedFormatLanguage(picked.format());
            if (strictPlayback && verified == null) {
                showNotice("Cannot verify this track’s language", 3000L);
                return;
            }
            if (strictPlayback) requiredLanguage = verified;
            manualAudioOverride = true;
            String persist = verified != null ? verified : picked.label;
            activity.onManualAudioSelected(canonicalTitleId, persist);
        }
        if (isManualUserChoice && type == C.TRACK_TYPE_VIDEO) manualVideoOverride = index >= 0;
        if (strictPlayback && type != C.TRACK_TYPE_TEXT) holdPlayback();
        engine.setTrackSelectionParameters(builder.build());
        if (strictPlayback) {
            if (type == C.TRACK_TYPE_VIDEO && !manualVideoOverride) chooseBestTracks();
            checkInputSoon();
        } else onTracksChanged(engine.getCurrentTracks());
    }

    void control(String command) {
        userAdjustedPlayback = true;
        String[] parts = command.split(":", 2);
        int index = parts.length == 2 ? Integer.parseInt(parts[1]) : 0;
        switch (parts[0]) {
            case "toggle":
                if (nextCountdownActive) { triggerNextNow(); return; }
                if (engine.getPlayWhenReady() && engine.getPlaybackState() != Player.STATE_ENDED) { pause(); break; }
            case "play":
                if (engine.getPlaybackState() == Player.STATE_ENDED) engine.seekTo(0);
                playRequested = true;
                if (!strictPlayback || authorized) engine.play();
                break;
            case "pause":
                pause();
                break;
            case "seek":
                if (!engine.isCurrentMediaItemSeekable()) {
                    showNotice("Seeking isn’t available on this stream · Try Streams", 6000L);
                    break;
                }
                seekFromSec = Math.max(0L, engine.getCurrentPosition() / 1000L);
                seekTargetSec = Math.max(0L, index);
                seekStartedElapsedMs = SystemClock.uptimeMillis();
                seekInProgress = true;
                Log.i(TAG, "Seek requested: from=" + seekFromSec + "s to=" + seekTargetSec + "s");
                engine.seekTo(index * 1000L);
                break;
            case "forward":
                if (!engine.isCurrentMediaItemSeekable()) {
                    showNotice("Seeking isn’t available on this stream · Try Streams", 6000L);
                    break;
                }
                seekFromSec = Math.max(0L, engine.getCurrentPosition() / 1000L);
                seekTargetSec = seekFromSec + 10L;
                seekStartedElapsedMs = SystemClock.uptimeMillis();
                seekInProgress = true;
                engine.seekForward();
                break;
            case "rewind":
                if (!engine.isCurrentMediaItemSeekable()) {
                    showNotice("Seeking isn’t available on this stream · Try Streams", 6000L);
                    break;
                }
                seekFromSec = Math.max(0L, engine.getCurrentPosition() / 1000L);
                seekTargetSec = Math.max(0L, seekFromSec - 10L);
                seekStartedElapsedMs = SystemClock.uptimeMillis();
                seekInProgress = true;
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
                .put("rendered", hasRenderedFirstFrame())
                .put("seekable", engine.isCurrentMediaItemSeekable())
                .put("width", vs.width)
                .put("height", vs.height)
                .put("qualityTag", qTag)
                .put("activeAudio", activeAudioLabel)
                .put("speedIndex", speed)
                .put("fitIndex", fit)
                .put("ended", engine.getPlaybackState() == Player.STATE_ENDED)
                .put("buffering", engine.getPlaybackState() == Player.STATE_BUFFERING || engine.getPlaybackState() == Player.STATE_IDLE)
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
        video.setKeepScreenOn(playing);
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
