package com.couchweb.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Hardware-accelerated native video player overlay using Android MediaPlayer + SurfaceView.
 * Offloads HLS (.m3u8) and MP4 playback directly to the TV's hardware decoder,
 * bypassing browser/DOM overhead completely.
 */
public class NativePlayerOverlay extends FrameLayout implements SurfaceHolder.Callback {
    public interface Listener {
        void onPlaybackUpdate();
        void onFallbackToWeb(String reason);
        void onClosed();
    }

    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SurfaceView surfaceView;
    private final LinearLayout osdBar;
    private final TextView osdTitle;
    private final TextView osdStatus;
    private final TextView osdTime;
    private final View osdProgressTrack;
    private final View osdProgressFill;
    private final ProgressBar bufferingSpinner;

    private MediaPlayer mediaPlayer;
    private boolean surfaceReady = false;
    private boolean active = false;
    private boolean prepared = false;
    private boolean buffering = false;
    private int pendingSeekMs = 0;
    private int videoWidth = 0;
    private int videoHeight = 0;

    private String pendingUrl;
    private Map<String, String> pendingHeaders;

    private final Runnable hideOsdRunnable = this::fadeOutOsd;

    private void fadeOutOsd() {
        if (prepared && isPlaying()) {
            osdBar.animate().alpha(0f).setDuration(280).start();
        }
    }

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            updateOsdUi();
            listener.onPlaybackUpdate();
            handler.postDelayed(this, 600L);
        }
    };

    public NativePlayerOverlay(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setBackgroundColor(Color.BLACK);
        setVisibility(View.GONE);
        setClickable(true);

        surfaceView = new SurfaceView(context);
        surfaceView.getHolder().addCallback(this);
        FrameLayout.LayoutParams svLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        addView(surfaceView, svLp);

        bufferingSpinner = new ProgressBar(context);
        bufferingSpinner.setIndeterminate(true);
        bufferingSpinner.setVisibility(View.GONE);
        addView(bufferingSpinner, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));

        // Bottom cinema OSD
        osdBar = new LinearLayout(context);
        osdBar.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable osdBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, Color.parseColor("#DD05080F")});
        osdBar.setBackground(osdBg);
        osdBar.setPadding(dp(44), dp(36), dp(44), dp(28));

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        osdTitle = new TextView(context);
        osdTitle.setTextColor(Color.WHITE);
        osdTitle.setTextSize(20);
        osdTitle.setTypeface(Typeface.DEFAULT_BOLD);
        osdTitle.setSingleLine(true);
        topRow.addView(osdTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        osdStatus = new TextView(context);
        osdStatus.setTextColor(Color.parseColor("#60A5FA"));
        osdStatus.setTextSize(13);
        osdStatus.setTypeface(Typeface.DEFAULT_BOLD);
        osdStatus.setPadding(dp(12), dp(4), dp(12), dp(4));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Color.parseColor("#223B82F6"));
        pill.setCornerRadius(dp(99));
        pill.setStroke(dp(1), Color.parseColor("#5560A5FA"));
        osdStatus.setBackground(pill);
        topRow.addView(osdStatus);

        osdBar.addView(topRow);

        FrameLayout trackWrap = new FrameLayout(context);
        osdProgressTrack = new View(context);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Color.parseColor("#44FFFFFF"));
        trackBg.setCornerRadius(dp(4));
        osdProgressTrack.setBackground(trackBg);
        trackWrap.addView(osdProgressTrack, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6), Gravity.CENTER_VERTICAL));

        osdProgressFill = new View(context);
        GradientDrawable fillBg = new GradientDrawable();
        fillBg.setColor(Color.parseColor("#3B82F6"));
        fillBg.setCornerRadius(dp(4));
        osdProgressFill.setBackground(fillBg);
        trackWrap.addView(osdProgressFill, new FrameLayout.LayoutParams(0, dp(6), Gravity.CENTER_VERTICAL));

        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(16));
        trackLp.topMargin = dp(12);
        trackLp.bottomMargin = dp(6);
        osdBar.addView(trackWrap, trackLp);

        osdTime = new TextView(context);
        osdTime.setTextColor(Color.parseColor("#CBD5E1"));
        osdTime.setTextSize(14);
        osdTime.setTypeface(Typeface.MONOSPACE);
        osdBar.addView(osdTime);

        addView(osdBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    public void play(String url, Map<String, String> headers, String title, int startMs) {
        releasePlayer();
        this.active = true;
        this.prepared = false;
        this.buffering = true;
        this.pendingSeekMs = Math.max(0, startMs);
        this.pendingUrl = url;
        this.pendingHeaders = headers != null ? new HashMap<>(headers) : new HashMap<>();

        osdTitle.setText(title != null && !title.isEmpty() ? title : "Hardware Video Player");
        osdStatus.setText("Loading Hardware Stream...");
        osdTime.setText("00:00 / --:--");
        bufferingSpinner.setVisibility(View.VISIBLE);
        setVisibility(View.VISIBLE);
        bringToFront();
        showOsd();

        if (surfaceReady) {
            startMediaPlayer();
        }
        handler.removeCallbacks(progressTicker);
        handler.postDelayed(progressTicker, 600L);
        listener.onPlaybackUpdate();
    }

    private void startMediaPlayer() {
        if (!active || pendingUrl == null || !surfaceReady) return;
        releasePlayer();
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build());
            mediaPlayer.setDisplay(surfaceView.getHolder());
            mediaPlayer.setScreenOnWhilePlaying(true);
            mediaPlayer.setDataSource(getContext(), Uri.parse(pendingUrl), pendingHeaders);

            mediaPlayer.setOnPreparedListener(mp -> {
                if (!active) return;
                prepared = true;
                buffering = false;
                bufferingSpinner.setVisibility(View.GONE);
                if (pendingSeekMs > 1000 && mp.getDuration() > pendingSeekMs) {
                    mp.seekTo(pendingSeekMs);
                }
                mp.start();
                osdStatus.setText("Hardware 60fps");
                updateOsdUi();
                showOsd();
                listener.onPlaybackUpdate();
            });

            mediaPlayer.setOnVideoSizeChangedListener((mp, w, h) -> {
                videoWidth = w;
                videoHeight = h;
                updateVideoAspectRatio();
            });

            mediaPlayer.setOnInfoListener((mp, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    buffering = true;
                    bufferingSpinner.setVisibility(View.VISIBLE);
                    osdStatus.setText("Buffering...");
                    showOsd();
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END
                        || what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    buffering = false;
                    bufferingSpinner.setVisibility(View.GONE);
                    osdStatus.setText(isPlaying() ? "Hardware 60fps" : "Paused");
                    showOsd();
                }
                return false;
            });

            mediaPlayer.setOnCompletionListener(mp -> {
                osdStatus.setText("Finished");
                showOsd();
                listener.onPlaybackUpdate();
            });

            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                stopInternal(false);
                listener.onFallbackToWeb("Stream requires web player (err " + what + "/" + extra + ")");
                return true;
            });

            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            stopInternal(false);
            listener.onFallbackToWeb("Stream requires web player");
        }
    }

    public void togglePlayPause() {
        if (!active || !prepared || mediaPlayer == null) return;
        try {
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
                osdStatus.setText("Paused");
            } else {
                mediaPlayer.start();
                osdStatus.setText("Hardware 60fps");
            }
            updateOsdUi();
            showOsd();
            listener.onPlaybackUpdate();
        } catch (Exception ignored) {
        }
    }

    public void seekBy(int deltaMs) {
        if (!active || !prepared || mediaPlayer == null) return;
        try {
            int dur = mediaPlayer.getDuration();
            int next = Math.max(0, mediaPlayer.getCurrentPosition() + deltaMs);
            if (dur > 0) next = Math.min(dur - 500, next);
            mediaPlayer.seekTo(next);
            updateOsdUi();
            showOsd();
            listener.onPlaybackUpdate();
        } catch (Exception ignored) {
        }
    }

    public void seekTo(int positionMs) {
        if (!active || !prepared || mediaPlayer == null) return;
        try {
            int dur = mediaPlayer.getDuration();
            int target = Math.max(0, positionMs);
            if (dur > 0) target = Math.min(dur - 500, target);
            mediaPlayer.seekTo(target);
            updateOsdUi();
            showOsd();
            listener.onPlaybackUpdate();
        } catch (Exception ignored) {
        }
    }

    public void stop() {
        stopInternal(true);
    }

    private void stopInternal(boolean notifyClose) {
        active = false;
        prepared = false;
        buffering = false;
        handler.removeCallbacks(progressTicker);
        handler.removeCallbacks(hideOsdRunnable);
        releasePlayer();
        bufferingSpinner.setVisibility(View.GONE);
        setVisibility(View.GONE);
        if (notifyClose) {
            listener.onClosed();
        }
        listener.onPlaybackUpdate();
    }

    private void releasePlayer() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
    }

    public boolean isActive() { return active; }

    public boolean isPlaying() {
        try {
            return active && prepared && mediaPlayer != null && mediaPlayer.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isBuffering() { return active && buffering; }

    public int getPositionMs() {
        try {
            return (active && prepared && mediaPlayer != null) ? Math.max(0, mediaPlayer.getCurrentPosition()) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public int getDurationMs() {
        try {
            return (active && prepared && mediaPlayer != null) ? Math.max(0, mediaPlayer.getDuration()) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public void showOsd() {
        osdBar.animate().cancel();
        osdBar.setAlpha(1f);
        handler.removeCallbacks(hideOsdRunnable);
        if (prepared && isPlaying()) {
            handler.postDelayed(hideOsdRunnable, 3500L);
        }
    }

    private void updateOsdUi() {
        int pos = getPositionMs();
        int dur = getDurationMs();
        osdTime.setText(formatTime(pos) + "  /  " + (dur > 0 ? formatTime(dur) : "--:--"));
        int trackW = osdProgressTrack.getWidth();
        if (trackW > 0 && dur > 0) {
            int fillW = Math.max(0, Math.min(trackW, (int) ((long) trackW * pos / dur)));
            ViewGroup.LayoutParams lp = osdProgressFill.getLayoutParams();
            if (lp.width != fillW) {
                lp.width = fillW;
                osdProgressFill.setLayoutParams(lp);
            }
        }
    }

    private void updateVideoAspectRatio() {
        if (videoWidth <= 0 || videoHeight <= 0) return;
        int parentW = getWidth() > 0 ? getWidth() : 1920;
        int parentH = getHeight() > 0 ? getHeight() : 1080;
        float videoAspect = (float) videoWidth / videoHeight;
        float parentAspect = (float) parentW / parentH;
        int targetW = parentW;
        int targetH = parentH;
        if (videoAspect > parentAspect) {
            targetH = Math.round(parentW / videoAspect);
        } else {
            targetW = Math.round(parentH * videoAspect);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surfaceView.getLayoutParams();
        lp.width = targetW;
        lp.height = targetH;
        lp.gravity = Gravity.CENTER;
        surfaceView.setLayoutParams(lp);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateVideoAspectRatio();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        if (active && mediaPlayer == null && pendingUrl != null) {
            startMediaPlayer();
        } else if (mediaPlayer != null) {
            try { mediaPlayer.setDisplay(holder); } catch (Exception ignored) {}
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
    }

    private static String formatTime(int ms) {
        int totalSec = Math.max(0, ms / 1000);
        int h = totalSec / 3600;
        int m = (totalSec % 3600) / 60;
        int s = totalSec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
