package com.couchweb.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * 60fps GPU-locked virtual cursor.
 * Uses a tiny pre-rendered hardware-layered ImageView moved purely via translationX/Y
 * on Android's RenderThread, with Choreographer VSync glide interpolation to eliminate Wi-Fi jitter.
 */
public class CursorController {
    public interface HoverCallback {
        void onHover(float x, float y);
    }

    private final FrameLayout container;
    private final ImageView cursorView;
    private final ImageView rippleView;
    private final HoverCallback hoverCallback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private final int rippleHalfPx;

    private float targetX = 960f;
    private float targetY = 540f;
    private float displayX = 960f;
    private float displayY = 540f;
    private boolean visible = false;
    private boolean animating = false;
    private long lastHoverMs = 0L;
    private volatile float speedMultiplier = 1.0f;

    private final Runnable hideRunnable = this::fadeOutCursor;
    private final Runnable settleHoverRunnable = this::runSettleHover;

    private void fadeOutCursor() {
        visible = false;
        cursorView.animate().alpha(0f).setDuration(220).withEndAction(() -> {
            if (!visible) cursorView.setVisibility(View.INVISIBLE);
        }).start();
    }

    private void runSettleHover() {
        if (visible && hoverCallback != null) {
            hoverCallback.onHover(targetX, targetY);
        }
    }

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            float dx = targetX - displayX;
            float dy = targetY - displayY;
            if (Math.abs(dx) < 0.4f && Math.abs(dy) < 0.4f) {
                displayX = targetX;
                displayY = targetY;
                applyTranslation();
                animating = false;
                return;
            }
            // Crisp glide interpolation (~0.52 per 16.6ms frame: instant feel, zero jitter)
            displayX += dx * 0.52f;
            displayY += dy * 0.52f;
            applyTranslation();
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    public CursorController(Context context, FrameLayout parent, HoverCallback hoverCallback) {
        this.container = parent;
        this.hoverCallback = hoverCallback;
        this.density = context.getResources().getDisplayMetrics().density;

        int cursorSizePx = Math.round(46 * density);
        int rippleSizePx = Math.round(64 * density);
        this.rippleHalfPx = rippleSizePx / 2;

        // Pre-rendered ripple ring (GPU layer)
        rippleView = new ImageView(context);
        rippleView.setImageBitmap(renderRippleBitmap(rippleSizePx));
        rippleView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        rippleView.setClickable(false);
        rippleView.setFocusable(false);
        rippleView.setVisibility(View.INVISIBLE);
        parent.addView(rippleView, new FrameLayout.LayoutParams(rippleSizePx, rippleSizePx));

        // Pre-rendered high-contrast couch cursor sprite (GPU layer)
        cursorView = new ImageView(context);
        cursorView.setImageBitmap(renderCursorBitmap(cursorSizePx));
        cursorView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        cursorView.setClickable(false);
        cursorView.setFocusable(false);
        cursorView.setVisibility(View.INVISIBLE);
        cursorView.setAlpha(0f);
        parent.addView(cursorView, new FrameLayout.LayoutParams(cursorSizePx, cursorSizePx));
    }

    public void setSpeedMultiplier(float mult) {
        this.speedMultiplier = Math.max(0.5f, Math.min(2.2f, mult));
    }

    public float getSpeedMultiplier() {
        return speedMultiplier;
    }

    public void bringToFront() {
        rippleView.bringToFront();
        cursorView.bringToFront();
    }

    public void moveBy(float dx, float dy) {
        int w = container.getWidth() > 0 ? container.getWidth() : 1920;
        int h = container.getHeight() > 0 ? container.getHeight() : 1080;
        targetX = Math.max(0f, Math.min(w - 1f, targetX + dx * speedMultiplier));
        targetY = Math.max(0f, Math.min(h - 1f, targetY + dy * speedMultiplier));
        show();
        startGlide();

        // Smart hover throttling: max ~8Hz during fast motion, plus exact hover when settling
        long now = android.os.SystemClock.uptimeMillis();
        if (hoverCallback != null && now - lastHoverMs >= 125L) {
            lastHoverMs = now;
            hoverCallback.onHover(targetX, targetY);
        }
        handler.removeCallbacks(settleHoverRunnable);
        handler.postDelayed(settleHoverRunnable, 90L);
    }

    public void setPosition(float x, float y) {
        int w = container.getWidth() > 0 ? container.getWidth() : 1920;
        int h = container.getHeight() > 0 ? container.getHeight() : 1080;
        targetX = displayX = Math.max(0f, Math.min(w - 1f, x));
        targetY = displayY = Math.max(0f, Math.min(h - 1f, y));
        show();
        applyTranslation();
    }

    public void triggerClickRipple() {
        show();
        rippleView.animate().cancel();
        rippleView.setVisibility(View.VISIBLE);
        rippleView.setTranslationX(targetX - rippleHalfPx);
        rippleView.setTranslationY(targetY - rippleHalfPx);
        rippleView.setScaleX(0.35f);
        rippleView.setScaleY(0.35f);
        rippleView.setAlpha(0.95f);
        rippleView.animate()
                .scaleX(1.25f)
                .scaleY(1.25f)
                .alpha(0f)
                .setDuration(260)
                .withEndAction(() -> rippleView.setVisibility(View.INVISIBLE))
                .start();
    }

    public void hideNow() {
        handler.removeCallbacks(hideRunnable);
        handler.removeCallbacks(settleHoverRunnable);
        visible = false;
        cursorView.animate().cancel();
        cursorView.setVisibility(View.INVISIBLE);
        cursorView.setAlpha(0f);
    }

    public float getCursorX() { return targetX; }
    public float getCursorY() { return targetY; }

    private void show() {
        if (!visible) {
            visible = true;
            cursorView.animate().cancel();
            cursorView.setVisibility(View.VISIBLE);
            cursorView.setAlpha(1f);
            bringToFront();
        }
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, 4500L);
    }

    private void startGlide() {
        if (!animating) {
            animating = true;
            Choreographer.getInstance().postFrameCallback(frameCallback);
        }
    }

    private void applyTranslation() {
        // Offset by 4*density so the arrow tip aligns exactly with (displayX, displayY)
        float pad = 4f * density;
        cursorView.setTranslationX(displayX - pad);
        cursorView.setTranslationY(displayY - pad);
    }

    private Bitmap renderCursorBitmap(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float s = size / 46f;
        float ox = 4f * s;
        float oy = 4f * s;

        Path p = new Path();
        p.moveTo(ox, oy);
        p.lineTo(ox, oy + 32f * s);
        p.lineTo(ox + 9.2f * s, oy + 24.5f * s);
        p.lineTo(ox + 15.8f * s, oy + 36.5f * s);
        p.lineTo(ox + 21.2f * s, oy + 33.8f * s);
        p.lineTo(ox + 14.6f * s, oy + 22f * s);
        p.lineTo(ox + 25f * s, oy + 22f * s);
        p.close();

        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(6.5f * s);
        glow.setStrokeJoin(Paint.Join.ROUND);
        glow.setColor(Color.parseColor("#773B82F6"));
        c.drawPath(p, glow);

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3.2f * s);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(Color.parseColor("#0B1120"));
        c.drawPath(p, stroke);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.WHITE);
        c.drawPath(p, fill);

        return bmp;
    }

    private Bitmap renderRippleBitmap(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float r = size / 2f - 4f;
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.parseColor("#3360A5FA"));
        c.drawCircle(size / 2f, size / 2f, r, fill);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3.5f);
        ring.setColor(Color.parseColor("#93C5FD"));
        c.drawCircle(size / 2f, size / 2f, r, ring);
        return bmp;
    }
}
