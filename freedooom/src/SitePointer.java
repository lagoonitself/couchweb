package com.freedooom.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

/** 60fps GPU-layered remote pointer with smooth acceleration, click ripple and edge scrolling. */
final class SitePointer extends FrameLayout {
    private static final long HOLD_MS = Math.min(420L, ViewConfiguration.getLongPressTimeout());
    private final float density;
    private final int rippleHalfPx;
    private final float tipPadPx;
    private final ImageView cursorView;
    private final ImageView rippleView;

    private float x, y;
    private boolean active;
    private float hoverJitter = 3f;
    private boolean leftHeld, rightHeld, upHeld, downHeld;
    private boolean gliding;
    private long lastFrameNanos;
    private long holdStartMs;
    private long lastHoverMs;
    private long lastScrollMs;
    private View activePage;

    private View heldPage;
    private Runnable heldLongAction;

    private final Runnable holdRunnable = () -> {
        View page = heldPage;
        Runnable action = heldLongAction;
        heldPage = null;
        heldLongAction = null;
        if (page != null && page.isAttachedToWindow()) {
            if (action != null) action.run();
            else toggle(page);
        }
    };

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!active || activePage == null) {
                gliding = false;
                return;
            }
            int dirX = (rightHeld ? 1 : 0) - (leftHeld ? 1 : 0);
            int dirY = (downHeld ? 1 : 0) - (upHeld ? 1 : 0);
            if (dirX == 0 && dirY == 0) {
                gliding = false;
                dispatchHover(activePage, x, y);
                return;
            }
            float dt = lastFrameNanos > 0 ? Math.min(0.05f, (frameTimeNanos - lastFrameNanos) / 1e9f) : 0.016f;
            lastFrameNanos = frameTimeNanos;

            long now = SystemClock.uptimeMillis();
            float heldSec = Math.min(1f, Math.max(0f, (now - holdStartMs) / 480f));
            // Smooth cubic ramp: fine 270 dp/s precision at tap -> brisk 1250 dp/s across 4K TV
            float speedDp = 270f + (980f * heldSec * heldSec * (3f - 2f * heldSec));
            float mag = (dirX != 0 && dirY != 0) ? 0.7071f : 1f;
            float dx = dirX * mag * speedDp * density * dt;
            float dy = dirY * mag * speedDp * density * dt;

            int w = getWidth() > 0 ? getWidth() : 1920;
            int h = getHeight() > 0 ? getHeight() : 1080;
            x = Math.max(0f, Math.min(w - 1f, x + dx));
            y = Math.max(0f, Math.min(h - 1f, y + dy));
            applyPosition();

            // Edge auto-scroll when pushing into top/bottom edges
            float edge = 24f * density;
            if (((dirY < 0 && y <= edge) || (dirY > 0 && y >= h - edge)) && now - lastScrollMs >= 50L) {
                lastScrollMs = now;
                dispatchScroll(activePage, x, y, -dirY * 1.4f);
            }

            // Throttle hover dispatch (~18Hz) during fast motion; exact hover fires on release
            if (now - lastHoverMs >= 55L) {
                lastHoverMs = now;
                dispatchHover(activePage, x, y);
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    SitePointer(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setClickable(false);
        setFocusable(false);

        int cursorPx = Math.round(42 * density);
        int ripplePx = Math.round(58 * density);
        rippleHalfPx = ripplePx / 2;
        tipPadPx = 4f * density;

        rippleView = new ImageView(context);
        rippleView.setImageBitmap(renderRippleBitmap(ripplePx));
        rippleView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        rippleView.setClickable(false);
        rippleView.setFocusable(false);
        rippleView.setVisibility(INVISIBLE);
        addView(rippleView, new LayoutParams(ripplePx, ripplePx));

        cursorView = new ImageView(context);
        cursorView.setImageBitmap(renderCursorBitmap(cursorPx));
        cursorView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        cursorView.setClickable(false);
        cursorView.setFocusable(false);
        cursorView.setVisibility(INVISIBLE);
        cursorView.setAlpha(0f);
        addView(cursorView, new LayoutParams(cursorPx, cursorPx));
    }

    boolean isPointerVisible() {
        return active;
    }

    void cancelHold() {
        removeCallbacks(holdRunnable);
        heldPage = null;
        heldLongAction = null;
        clearDirections();
    }

    private void clearDirections() {
        leftHeld = rightHeld = upHeld = downHeld = false;
        gliding = false;
        lastFrameNanos = 0L;
    }

    boolean hidePointer() {
        cancelHold();
        if (!active) return false;
        active = false;
        activePage = null;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            cursorView.setAlpha(0f);
            cursorView.setVisibility(INVISIBLE);
            return true;
        }
        cursorView.animate().alpha(0f).setDuration(140).setInterpolator(TvUi.EASE).withEndAction(() -> {
            if (!active) cursorView.setVisibility(INVISIBLE);
        }).start();
        return true;
    }

    void showPointer(View page) {
        if (active) return;
        active = true;
        activePage = page;
        int w = getWidth() > 0 ? getWidth() : page.getWidth();
        int h = getHeight() > 0 ? getHeight() : page.getHeight();
        x = w / 2f;
        y = h / 2f;
        bringToFront();
        cursorView.animate().cancel();
        cursorView.setVisibility(VISIBLE);
        applyPosition();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            cursorView.setAlpha(1f);
        } else {
            cursorView.setAlpha(0f);
            cursorView.animate().alpha(1f).setDuration(120).setInterpolator(TvUi.EASE).start();
        }
        dispatchHover(page, x, y);
        Toast.makeText(getContext(), "Arrows move · OK clicks · Back exits pointer", Toast.LENGTH_SHORT).show();
    }

    void toggle(View page) {
        if (hidePointer()) return;
        showPointer(page);
    }

    /** Wake touch-only players (e.g. Catflix) whose toolbar unmounts until tapped. */
    void reveal(View page) {
        float wx = page.getWidth() * 0.5f;
        float wy = page.getHeight() * 0.38f;
        dispatchClick(page, wx, wy);
    }

    /** Safely wake hover-hidden player toolbars without clicking, pausing, or touching the timeline bar. */
    void wakeHover(View page) {
        float wx = page.getWidth() * 0.14f;
        float wy = page.getHeight() * 0.22f;
        dispatchHover(page, wx, wy);
    }

    /** Gently jitter OS-level mouse hover in the upper-left video area so players never auto-hide or trigger timeline tooltips. */
    void keepHoverAwake(View page) {
        if (active || page == null || page.getWidth() <= 0 || page.getHeight() <= 0) return;
        hoverJitter = -hoverJitter;
        float wx = page.getWidth() * 0.14f + hoverJitter * density;
        float wy = page.getHeight() * 0.22f;
        dispatchHover(page, wx, wy);
    }

    /** Move synthetic hover to the corner when site UI closes so no hover tooltip stays stuck on screen. */
    void parkHoverAway(View page) {
        if (active || page == null || page.getWidth() <= 0 || page.getHeight() <= 0) return;
        dispatchHover(page, 2f, 2f);
    }

    boolean key(KeyEvent event, View page, boolean instantOkInUi, Runnable shortOK, Runnable longOK) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_PROG_BLUE || code == KeyEvent.KEYCODE_BOOKMARK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) toggle(page);
            return true;
        }

        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (active) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    triggerClickRipple();
                    dispatchClick(page, x, y);
                }
                return true;
            }
            // Inside an open settings menu or controls bar, fire OK immediately on ACTION_DOWN (0ms lag).
            if (instantOkInUi) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    cancelHold();
                    if (event.getRepeatCount() == 0) shortOK.run();
                }
                return true;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                cancelHold();
                heldPage = page;
                heldLongAction = longOK;
                postDelayed(holdRunnable, HOLD_MS);
            } else if (event.getAction() == KeyEvent.ACTION_DOWN && event.isLongPress() && heldPage != null) {
                removeCallbacks(holdRunnable);
                holdRunnable.run();
            } else if (event.getAction() == KeyEvent.ACTION_UP && heldPage != null) {
                boolean tap = heldPage == page && !event.isCanceled();
                Runnable action = heldLongAction;
                cancelHold();
                if (tap) {
                    if (event.getEventTime() - event.getDownTime() >= HOLD_MS) {
                        if (action != null) action.run();
                        else toggle(page);
                    } else {
                        shortOK.run();
                    }
                }
            }
            return true;
        }

        if (!active) return false;

        boolean isLeft = code == KeyEvent.KEYCODE_DPAD_LEFT;
        boolean isRight = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean isUp = code == KeyEvent.KEYCODE_DPAD_UP;
        boolean isDown = code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!isLeft && !isRight && !isUp && !isDown) return false;

        activePage = page;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            boolean wasIdle = !leftHeld && !rightHeld && !upHeld && !downHeld;
            if (isLeft) leftHeld = true;
            if (isRight) rightHeld = true;
            if (isUp) upHeld = true;
            if (isDown) downHeld = true;
            if (event.getRepeatCount() == 0) {
                // Immediate crisp nudge on tap so single taps feel instant
                float tapStep = 10f * density;
                int w = getWidth() > 0 ? getWidth() : 1920;
                int h = getHeight() > 0 ? getHeight() : 1080;
                if (isLeft) x = Math.max(0f, x - tapStep);
                if (isRight) x = Math.min(w - 1f, x + tapStep);
                if (isUp) y = Math.max(0f, y - tapStep);
                if (isDown) y = Math.min(h - 1f, y + tapStep);
                applyPosition();
                dispatchHover(page, x, y);
            }
            if (wasIdle) {
                holdStartMs = SystemClock.uptimeMillis();
                lastFrameNanos = 0L;
            }
            if (!gliding) {
                gliding = true;
                Choreographer.getInstance().postFrameCallback(frameCallback);
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (isLeft) leftHeld = false;
            if (isRight) rightHeld = false;
            if (isUp) upHeld = false;
            if (isDown) downHeld = false;
            if (!leftHeld && !rightHeld && !upHeld && !downHeld) {
                dispatchHover(page, x, y);
            }
        }
        return true;
    }

    private void applyPosition() {
        cursorView.setTranslationX(x - tipPadPx);
        cursorView.setTranslationY(y - tipPadPx);
    }

    private void triggerClickRipple() {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        rippleView.animate().cancel();
        rippleView.setVisibility(VISIBLE);
        rippleView.setTranslationX(x - rippleHalfPx);
        rippleView.setTranslationY(y - rippleHalfPx);
        rippleView.setScaleX(0.35f);
        rippleView.setScaleY(0.35f);
        rippleView.setAlpha(0.92f);
        rippleView.animate()
                .scaleX(1.3f)
                .scaleY(1.3f)
                .alpha(0f)
                .setDuration(200)
                .setInterpolator(TvUi.EASE)
                .withEndAction(() -> rippleView.setVisibility(INVISIBLE))
                .start();
    }

    private void dispatchClick(View page, float cx, float cy) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, cx, cy, 0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        MotionEvent up = MotionEvent.obtain(now, now + 24, MotionEvent.ACTION_UP, cx, cy, 0);
        up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        page.dispatchTouchEvent(down);
        page.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
    }

    private void dispatchHover(View page, float hx, float hy) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties mouse = new MotionEvent.PointerProperties();
        mouse.id = 0;
        mouse.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords pos = new MotionEvent.PointerCoords();
        pos.x = hx;
        pos.y = hy;
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, 1,
                new MotionEvent.PointerProperties[]{mouse}, new MotionEvent.PointerCoords[]{pos},
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        page.dispatchGenericMotionEvent(e);
        e.recycle();
    }

    private void dispatchScroll(View page, float sx, float sy, float vScroll) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties mouse = new MotionEvent.PointerProperties();
        mouse.id = 0;
        mouse.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords pos = new MotionEvent.PointerCoords();
        pos.x = sx;
        pos.y = sy;
        pos.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{mouse}, new MotionEvent.PointerCoords[]{pos},
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        page.dispatchGenericMotionEvent(e);
        e.recycle();
    }

    private Bitmap renderCursorBitmap(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float s = size / 42f;
        float ox = 4f * s;
        float oy = 4f * s;

        Path p = new Path();
        p.moveTo(ox, oy);
        p.lineTo(ox, oy + 29f * s);
        p.lineTo(ox + 8.4f * s, oy + 22.4f * s);
        p.lineTo(ox + 14.4f * s, oy + 33.4f * s);
        p.lineTo(ox + 19.4f * s, oy + 30.8f * s);
        p.lineTo(ox + 13.4f * s, oy + 20f * s);
        p.lineTo(ox + 23f * s, oy + 20f * s);
        p.close();

        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(6f * s);
        glow.setStrokeJoin(Paint.Join.ROUND);
        glow.setColor(0x66000000);
        c.drawPath(p, glow);

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3f * s);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(0xff101010);
        c.drawPath(p, stroke);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0xffffffff);
        c.drawPath(p, fill);
        return bmp;
    }

    private Bitmap renderRippleBitmap(int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float r = size / 2f - 4f;
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0x33e50914);
        c.drawCircle(size / 2f, size / 2f, r, fill);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3.5f);
        ring.setColor(0xffffffff);
        c.drawCircle(size / 2f, size / 2f, r, ring);
        return bmp;
    }
}
