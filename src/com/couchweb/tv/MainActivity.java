package com.couchweb.tv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity implements RemoteServer.Listener {
    private static final int SERVER_PORT = 8080;
    private static final String PREFS = "couchweb_prefs";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private FrameLayout rootLayout;
    private WebView webView;
    private FrameLayout fullscreenContainer;
    private View customFullscreenView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private NativePlayerOverlay nativePlayer;
    private LinearLayout homeOverlay;
    private LinearLayout homeBookmarksContainer;
    private ScrollView homeScroll;
    private TextView homeStatusBadge;
    private TextView homeUrlText;
    private ImageView homeQrView;
    private CursorController cursorController;

    private AdBlocker adBlocker;
    private BookmarkStore bookmarkStore;
    private RemoteServer remoteServer;
    private AudioManager audioManager;
    private SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private String shieldJs = "";
    private volatile boolean desktopMode = true;
    private volatile boolean turboMode = true;
    private volatile boolean isOnHome = true;
    private volatile String currentUrl = "";
    private volatile String currentTitle = "CouchWeb";
    private volatile int loadProgress = 100;
    private volatile int connectedPhones = 0;
    private JSONArray cachedTvApps;

    // Live WebView video state & detected hardware stream
    private volatile boolean webVideoHas = false;
    private volatile boolean webVideoPlaying = false;
    private volatile int webVideoPosMs = 0;
    private volatile int webVideoDurMs = 0;
    private volatile String detectedStreamUrl = "";
    private volatile Map<String, String> detectedStreamHeaders = new HashMap<>();

    private final Runnable broadcastDebounced = this::broadcastStateNow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        turboMode = prefs.getBoolean("turbo_mode", true);
        adBlocker = new AdBlocker(this);
        bookmarkStore = new BookmarkStore(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        shieldJs = loadAssetText("shield.js");

        buildUi();
        cursorController.setSpeedMultiplier(prefs.getFloat("cursor_speed", 1.0f));

        remoteServer = new RemoteServer(this, SERVER_PORT, this);
        remoteServer.start();

        Intent intent = getIntent();
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getDataString() != null) {
            navigateTo(intent.getDataString());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getDataString() != null) {
            navigateTo(intent.getDataString());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        refreshHomeConnectionInfo();
    }

    @Override
    protected void onDestroy() {
        if (nativePlayer != null) nativePlayer.stop();
        if (remoteServer != null) remoteServer.stop();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }

    private void buildUi() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#0B0F17"));

        // 1. WebView (GPU hardware accelerated + high-priority renderer)
        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0B0F17"));
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        configureWebView(webView);
        rootLayout.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Fullscreen HTML5 Video Container
        fullscreenContainer = new FrameLayout(this);
        fullscreenContainer.setBackgroundColor(Color.BLACK);
        fullscreenContainer.setVisibility(View.GONE);
        rootLayout.addView(fullscreenContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. Native Hardware Video Player Overlay
        nativePlayer = new NativePlayerOverlay(this, new NativePlayerOverlay.Listener() {
            @Override
            public void onPlaybackUpdate() {
                scheduleBroadcast();
            }

            @Override
            public void onFallbackToWeb(String reason) {
                sendEventToPhones("toast", reason);
                webView.onResume();
                scheduleBroadcast();
            }

            @Override
            public void onClosed() {
                webView.onResume();
                hideSystemUi();
                scheduleBroadcast();
            }
        });
        rootLayout.addView(nativePlayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4. TV Home / QR Pairing Overlay
        homeOverlay = buildHomeOverlay();
        rootLayout.addView(homeOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 5. 60fps GPU-locked Virtual Cursor Sprite (always on top!)
        cursorController = new CursorController(this, rootLayout, this::dispatchHover);

        setContentView(rootLayout);
        refreshHomeBookmarks();
        refreshHomeConnectionInfo();
    }

    private LinearLayout buildHomeOverlay() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Color.parseColor("#0B0F17"));
        root.setPadding(dp(44), dp(36), dp(44), dp(36));
        root.setGravity(Gravity.CENTER_VERTICAL);

        // Left panel: Branding + QR code + URL
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable leftCard = new GradientDrawable();
        leftCard.setColor(Color.parseColor("#131A27"));
        leftCard.setCornerRadius(dp(20));
        leftCard.setStroke(dp(1), Color.parseColor("#243247"));
        left.setBackground(leftCard);
        left.setPadding(dp(28), dp(28), dp(28), dp(28));

        TextView title = new TextView(this);
        title.setText("CouchWeb");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Scan with iPhone or Android to control TV");
        subtitle.setTextColor(Color.parseColor("#94A3B8"));
        subtitle.setTextSize(14);
        subtitle.setPadding(0, dp(4), 0, dp(16));
        left.addView(subtitle);

        FrameLayout qrFrame = new FrameLayout(this);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setColor(Color.WHITE);
        qrBg.setCornerRadius(dp(14));
        qrFrame.setBackground(qrBg);
        qrFrame.setPadding(dp(10), dp(10), dp(10), dp(10));

        homeQrView = new ImageView(this);
        homeQrView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrFrame.addView(homeQrView, new FrameLayout.LayoutParams(dp(190), dp(190)));
        left.addView(qrFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        homeUrlText = new TextView(this);
        homeUrlText.setTextColor(Color.parseColor("#60A5FA"));
        homeUrlText.setTextSize(18);
        homeUrlText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        homeUrlText.setPadding(0, dp(16), 0, dp(8));
        left.addView(homeUrlText);

        homeStatusBadge = new TextView(this);
        homeStatusBadge.setTextSize(13);
        homeStatusBadge.setPadding(dp(14), dp(6), dp(14), dp(6));
        left.addView(homeStatusBadge);

        TextView tip = new TextView(this);
        tip.setText("iPhone: Safari -> Share -> Add to Home Screen");
        tip.setTextColor(Color.parseColor("#64748B"));
        tip.setTextSize(12);
        tip.setPadding(0, dp(12), 0, 0);
        left.addView(tip);

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(dp(340), ViewGroup.LayoutParams.WRAP_CONTENT);
        leftLp.rightMargin = dp(36);
        root.addView(left, leftLp);

        // Right panel: Saved Websites
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);

        TextView sitesHeader = new TextView(this);
        sitesHeader.setText("Saved Websites");
        sitesHeader.setTextColor(Color.WHITE);
        sitesHeader.setTextSize(22);
        sitesHeader.setTypeface(Typeface.DEFAULT_BOLD);
        sitesHeader.setPadding(0, 0, 0, dp(6));
        right.addView(sitesHeader);

        TextView sitesHint = new TextView(this);
        sitesHint.setText("Open any URL or add sites from your phone — Turbo Mode + Ad Shield active");
        sitesHint.setTextColor(Color.parseColor("#94A3B8"));
        sitesHint.setTextSize(14);
        sitesHint.setPadding(0, 0, 0, dp(18));
        right.addView(sitesHint);

        homeScroll = new ScrollView(this);
        homeScroll.setVerticalScrollBarEnabled(false);
        homeBookmarksContainer = new LinearLayout(this);
        homeBookmarksContainer.setOrientation(LinearLayout.VERTICAL);
        homeScroll.addView(homeBookmarksContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        right.addView(homeScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return root;
    }

    private void refreshHomeConnectionInfo() {
        String ip = getLocalIpAddress();
        String url = "http://" + ip + ":" + SERVER_PORT;
        homeUrlText.setText(url);
        try {
            Bitmap qr = QrCodeGenerator.generate(url, dp(220));
            homeQrView.setImageBitmap(qr);
        } catch (Exception ignored) {
        }

        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(20));
        if (connectedPhones > 0) {
            badgeBg.setColor(Color.parseColor("#133322"));
            badgeBg.setStroke(dp(1), Color.parseColor("#22C55E"));
            homeStatusBadge.setTextColor(Color.parseColor("#4ADE80"));
            homeStatusBadge.setText(connectedPhones == 1 ? "Phone Connected" : connectedPhones + " Phones Connected");
        } else {
            badgeBg.setColor(Color.parseColor("#1E293B"));
            badgeBg.setStroke(dp(1), Color.parseColor("#334155"));
            homeStatusBadge.setTextColor(Color.parseColor("#94A3B8"));
            homeStatusBadge.setText("Waiting for phone on Wi-Fi...");
        }
        homeStatusBadge.setBackground(badgeBg);
    }

    private void refreshHomeBookmarks() {
        homeBookmarksContainer.removeAllViews();
        JSONArray arr = bookmarkStore.getBookmarks();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            final String name = item.optString("name", "Site");
            final String url = item.optString("url", "");

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setPadding(dp(20), dp(14), dp(20), dp(14));

            final GradientDrawable normalBg = new GradientDrawable();
            normalBg.setColor(Color.parseColor("#131A27"));
            normalBg.setCornerRadius(dp(14));
            normalBg.setStroke(dp(1), Color.parseColor("#243247"));

            final GradientDrawable focusedBg = new GradientDrawable();
            focusedBg.setColor(Color.parseColor("#1D2B44"));
            focusedBg.setCornerRadius(dp(14));
            focusedBg.setStroke(dp(2), Color.parseColor("#60A5FA"));

            card.setBackground(normalBg);
            card.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(hasFocus ? focusedBg : normalBg));
            card.setOnClickListener(v -> navigateTo(url));

            TextView tvName = new TextView(this);
            tvName.setText(name);
            tvName.setTextColor(Color.WHITE);
            tvName.setTextSize(18);
            tvName.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(tvName);

            TextView tvUrl = new TextView(this);
            tvUrl.setText(url);
            tvUrl.setTextColor(Color.parseColor("#64748B"));
            tvUrl.setTextSize(13);
            tvUrl.setPadding(0, dp(2), 0, 0);
            card.addView(tvUrl);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            homeBookmarksContainer.addView(card, lp);
        }
    }

    private void configureWebView(WebView wv) {
        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(DESKTOP_UA);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);

        wv.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onBlocked(String kind, String target) {
                if ("popup".equals(kind)) adBlocker.blockedPopups.incrementAndGet();
                else if ("overlay".equals(kind)) adBlocker.blockedOverlays.incrementAndGet();
                else adBlocker.blockedAds.incrementAndGet();
                scheduleBroadcast();
            }

            @JavascriptInterface
            public void onVideoState(boolean hasVideo, boolean playing, int posMs, int durMs) {
                webVideoHas = hasVideo;
                webVideoPlaying = playing;
                webVideoPosMs = posMs;
                webVideoDurMs = durMs;
                scheduleBroadcast();
            }
        }, "CouchWebBridge");

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                if (adBlocker.shieldEnabled) {
                    adBlocker.blockedPopups.incrementAndGet();
                    scheduleBroadcast();
                }
                return false;
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                loadProgress = newProgress;
                scheduleBroadcast();
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (title != null && !title.isEmpty()) {
                    currentTitle = title;
                    if (currentUrl != null && currentUrl.startsWith("http")) {
                        bookmarkStore.recordHistory(title, currentUrl);
                    }
                    scheduleBroadcast();
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customFullscreenView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customFullscreenView = view;
                customViewCallback = callback;
                fullscreenContainer.removeAllViews();
                fullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                fullscreenContainer.setVisibility(View.VISIBLE);
                cursorController.bringToFront();
                hideSystemUi();
                scheduleBroadcast();
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreen();
            }
        });

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request == null) return null;
                Uri uri = request.getUrl();
                if (adBlocker.shouldBlockRequest(uri)) {
                    scheduleBroadcast();
                    return adBlocker.emptyResponse();
                }
                // Detect direct HLS (.m3u8) / MP4 streams for optional Native Hardware Player
                if (!isOnHome && adBlocker.isPlayableStreamUrl(uri)) {
                    String streamUrl = uri.toString();
                    boolean preferNew = detectedStreamUrl.isEmpty()
                            || (!detectedStreamUrl.contains(".m3u8") && streamUrl.contains(".m3u8"))
                            || !streamUrl.equals(detectedStreamUrl);
                    if (preferNew) {
                        Map<String, String> hdrs = new HashMap<>();
                        Map<String, String> reqHdrs = request.getRequestHeaders();
                        if (reqHdrs != null) {
                            for (Map.Entry<String, String> e : reqHdrs.entrySet()) {
                                String k = e.getKey();
                                if (k != null && (k.equalsIgnoreCase("Referer")
                                        || k.equalsIgnoreCase("Origin")
                                        || k.equalsIgnoreCase("User-Agent")
                                        || k.equalsIgnoreCase("Authorization"))) {
                                    hdrs.put(k, e.getValue());
                                }
                            }
                        }
                        if (!hdrs.containsKey("User-Agent")) {
                            hdrs.put("User-Agent", desktopMode ? DESKTOP_UA : MOBILE_UA);
                        }
                        String cookie = CookieManager.getInstance().getCookie(streamUrl);
                        if (cookie != null && !cookie.isEmpty()) {
                            hdrs.put("Cookie", cookie);
                        }
                        detectedStreamUrl = streamUrl;
                        detectedStreamHeaders = hdrs;
                        scheduleBroadcast();
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return false;
                if (!request.isForMainFrame()) return false;
                if (adBlocker.shouldBlockMainFrameRedirect(request.getUrl(), request.isRedirect())) {
                    sendEventToPhones("blocked_redirect", request.getUrl().toString());
                    scheduleBroadcast();
                    return true;
                }
                adBlocker.currentRootDomain = adBlocker.getRootDomain(request.getUrl().getHost());
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                currentUrl = url != null ? url : "";
                if (url != null && url.startsWith("http")) {
                    adBlocker.currentRootDomain = adBlocker.getRootDomain(Uri.parse(url).getHost());
                }
                detectedStreamUrl = "";
                webVideoHas = false;
                webVideoPlaying = false;
                webVideoPosMs = 0;
                webVideoDurMs = 0;
                injectShieldScript(view);
                scheduleBroadcast();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                currentUrl = url != null ? url : currentUrl;
                String t = view.getTitle();
                if (t != null && !t.isEmpty()) currentTitle = t;
                if (currentUrl.startsWith("http")) {
                    bookmarkStore.recordHistory(currentTitle, currentUrl);
                }
                injectShieldScript(view);
                scheduleBroadcast();
            }
        });
    }

    private void injectShieldScript(WebView view) {
        if (view == null || shieldJs.isEmpty()) return;
        view.evaluateJavascript(
                "window.__couchwebShield=" + adBlocker.shieldEnabled
                        + ";window.__couchwebTurbo=" + turboMode + ";", null);
        view.evaluateJavascript(shieldJs, null);
    }

    private void exitCustomFullscreen() {
        if (customFullscreenView == null) return;
        fullscreenContainer.removeAllViews();
        fullscreenContainer.setVisibility(View.GONE);
        customFullscreenView = null;
        if (customViewCallback != null) {
            try { customViewCallback.onCustomViewHidden(); } catch (Exception ignored) {}
            customViewCallback = null;
        }
        hideSystemUi();
        scheduleBroadcast();
    }

    private void navigateTo(String rawInput) {
        final String url = BookmarkStore.normalizeUrl(rawInput);
        if (url.isEmpty()) return;
        mainHandler.post(() -> {
            if (nativePlayer.isActive()) nativePlayer.stop();
            exitCustomFullscreen();
            isOnHome = false;
            homeOverlay.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            webView.onResume();
            Uri parsed = Uri.parse(url);
            adBlocker.currentRootDomain = adBlocker.getRootDomain(parsed.getHost());
            adBlocker.lastBlockedRedirect = "";
            detectedStreamUrl = "";
            webVideoHas = false;
            currentUrl = url;
            currentTitle = BookmarkStore.deriveName(url);
            webView.loadUrl(url);
            webView.requestFocus();
            scheduleBroadcast();
        });
    }

    private void showHome() {
        mainHandler.post(() -> {
            if (nativePlayer.isActive()) nativePlayer.stop();
            exitCustomFullscreen();
            webView.onPause();
            webView.loadUrl("about:blank");
            webView.onResume();
            isOnHome = true;
            currentUrl = "";
            currentTitle = "CouchWeb";
            detectedStreamUrl = "";
            webVideoHas = false;
            adBlocker.currentRootDomain = "";
            homeOverlay.setVisibility(View.VISIBLE);
            cursorController.hideNow();
            refreshHomeBookmarks();
            refreshHomeConnectionInfo();
            scheduleBroadcast();
        });
    }

    private void launchNativePlayer() {
        if (detectedStreamUrl == null || detectedStreamUrl.isEmpty()) return;
        exitCustomFullscreen();
        webView.evaluateJavascript("window.__couchweb && window.__couchweb.pauseAll()", null);
        webView.onPause();
        cursorController.hideNow();
        nativePlayer.play(detectedStreamUrl, detectedStreamHeaders, currentTitle, webVideoPosMs);
        cursorController.bringToFront();
        scheduleBroadcast();
    }

    private View getActiveTargetView() {
        if (nativePlayer != null && nativePlayer.isActive()) {
            return nativePlayer;
        }
        if (customFullscreenView != null && fullscreenContainer.getVisibility() == View.VISIBLE) {
            return fullscreenContainer;
        }
        if (!isOnHome) return webView;
        return homeOverlay;
    }

    private void dispatchTouchClick(float x, float y) {
        if (nativePlayer != null && nativePlayer.isActive()) {
            nativePlayer.showOsd();
            return;
        }
        View target = getActiveTargetView();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        MotionEvent up = MotionEvent.obtain(now, now + 35, MotionEvent.ACTION_UP, x, y, 0);
        up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        target.dispatchTouchEvent(down);
        target.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
    }

    private void dispatchHover(float x, float y) {
        if (isOnHome || (nativePlayer != null && nativePlayer.isActive())) return;
        View target = getActiveTargetView();
        long now = SystemClock.uptimeMillis();
        MotionEvent hover = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, y, 0);
        hover.setSource(InputDevice.SOURCE_MOUSE);
        target.dispatchGenericMotionEvent(hover);
        hover.recycle();
    }

    private void dispatchScroll(float dx, float dy) {
        if (isOnHome) {
            homeScroll.scrollBy(0, Math.round(dy));
            return;
        }
        if (nativePlayer != null && nativePlayer.isActive()) return;
        if (customFullscreenView == null) {
            float density = getResources().getDisplayMetrics().density;
            int xCss = Math.round(cursorController.getCursorX() / density);
            int yCss = Math.round(cursorController.getCursorY() / density);
            webView.evaluateJavascript(
                    "window.__couchweb && window.__couchweb.scroll("
                            + Math.round(dx) + "," + Math.round(dy) + "," + xCss + "," + yCss + ")",
                    null);
            return;
        }
        View target = getActiveTargetView();
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] props = { new MotionEvent.PointerProperties() };
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] coords = { new MotionEvent.PointerCoords() };
        coords[0].x = cursorController.getCursorX();
        coords[0].y = cursorController.getCursorY();
        coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, -dy / 45f);
        coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, dx / 45f);
        MotionEvent ev = MotionEvent.obtain(
                now, now, MotionEvent.ACTION_SCROLL,
                1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        target.dispatchGenericMotionEvent(ev);
        ev.recycle();
    }

    private void dispatchKeyCode(int keyCode) {
        View target = getActiveTargetView();
        // A touchpad tap can leave Android in touch mode with no focused card.
        // Start remote navigation at the first saved site in that case.
        if (target == homeOverlay && !homeOverlay.hasFocus() && homeBookmarksContainer.getChildCount() > 0
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            homeBookmarksContainer.getChildAt(0).requestFocusFromTouch();
            if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER) return;
        }
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
        KeyEvent up = new KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0);
        if (!target.dispatchKeyEvent(down)) super.dispatchKeyEvent(down);
        if (!target.dispatchKeyEvent(up)) super.dispatchKeyEvent(up);
    }

    private void dispatchTextFallback(String text, boolean submit) {
        KeyCharacterMap kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        KeyEvent[] events = kcm.getEvents(text.toCharArray());
        View target = getActiveTargetView();
        if (events != null) {
            for (KeyEvent e : events) target.dispatchKeyEvent(e);
        }
        if (submit) dispatchKeyCode(KeyEvent.KEYCODE_ENTER);
    }

    private void handleVideoCommand(String action, int arg) {
        if (nativePlayer != null && nativePlayer.isActive()) {
            if ("toggle".equals(action)) nativePlayer.togglePlayPause();
            else if ("seek".equals(action)) nativePlayer.seekBy(arg * 1000);
            else if ("seek_to".equals(action)) nativePlayer.seekTo(arg);
            else if ("fullscreen".equals(action)) nativePlayer.stop();
            return;
        }
        if (isOnHome) return;
        String js = "window.__couchweb && window.__couchweb.video("
                + JSONObject.quote(action) + "," + arg + ")";
        webView.evaluateJavascript(js, value -> {
            String res = value == null ? "" : value.replace("\"", "");
            if (res.startsWith("ok:")) return;
            if ("fullscreen".equals(action) && customFullscreenView != null) {
                exitCustomFullscreen();
                return;
            }
            if (res.startsWith("iframe:")) {
                String[] xy = res.substring(7).split(",");
                if (xy.length == 2) {
                    try {
                        float density = getResources().getDisplayMetrics().density;
                        float cx = Float.parseFloat(xy[0]) * density;
                        float cy = Float.parseFloat(xy[1]) * density;
                        if ("toggle".equals(action)) {
                            cursorController.setPosition(cx, cy);
                            cursorController.triggerClickRipple();
                            dispatchTouchClick(cx, cy);
                            return;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            if ("toggle".equals(action)) {
                dispatchKeyCode(KeyEvent.KEYCODE_SPACE);
            } else if ("seek".equals(action)) {
                dispatchKeyCode(arg >= 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
            } else if ("fullscreen".equals(action)) {
                dispatchKeyCode(KeyEvent.KEYCODE_F);
            } else if ("mute".equals(action)) {
                dispatchKeyCode(KeyEvent.KEYCODE_M);
            }
        });
    }

    @Override
    public void onCommand(String payload) {
        if (payload == null || payload.isEmpty()) return;

        // Zero-allocation fast-path for 60fps trackpad & scroll frames
        char first = payload.charAt(0);
        if (first == 'm' && payload.length() > 2 && payload.charAt(1) == ':') {
            int comma = payload.indexOf(',', 2);
            if (comma > 2) {
                try {
                    final float dx = Float.parseFloat(payload.substring(2, comma));
                    final float dy = Float.parseFloat(payload.substring(comma + 1));
                    mainHandler.post(() -> cursorController.moveBy(dx, dy));
                } catch (Exception ignored) {}
            }
            return;
        }
        if (first == 's' && payload.length() > 2 && payload.charAt(1) == ':') {
            int comma = payload.indexOf(',', 2);
            if (comma > 2) {
                try {
                    final float dx = Float.parseFloat(payload.substring(2, comma));
                    final float dy = Float.parseFloat(payload.substring(comma + 1));
                    mainHandler.post(() -> dispatchScroll(dx, dy));
                } catch (Exception ignored) {}
            }
            return;
        }
        if (payload.equals("c")) {
            mainHandler.post(() -> {
                cursorController.triggerClickRipple();
                dispatchTouchClick(cursorController.getCursorX(), cursorController.getCursorY());
            });
            return;
        }

        try {
            JSONObject cmd = new JSONObject(payload);
            String type = cmd.optString("type", "");

            mainHandler.post(() -> {
                switch (type) {
                    case "navigate":
                        navigateTo(cmd.optString("url", ""));
                        break;
                    case "home":
                        showHome();
                        break;
                    case "back":
                        handleBackAction();
                        break;
                    case "forward":
                        if (!isOnHome && !nativePlayer.isActive() && webView.canGoForward()) webView.goForward();
                        break;
                    case "reload":
                        if (!isOnHome && !nativePlayer.isActive()) webView.reload();
                        break;
                    case "cursor_move":
                        cursorController.moveBy((float) cmd.optDouble("dx", 0), (float) cmd.optDouble("dy", 0));
                        break;
                    case "cursor_click":
                        cursorController.triggerClickRipple();
                        dispatchTouchClick(cursorController.getCursorX(), cursorController.getCursorY());
                        break;
                    case "scroll":
                        dispatchScroll((float) cmd.optDouble("dx", 0), (float) cmd.optDouble("dy", 0));
                        break;
                    case "video":
                        handleVideoCommand(cmd.optString("action", "toggle"), cmd.optInt("arg", 0));
                        break;
                    case "native_play":
                        launchNativePlayer();
                        break;
                    case "native_close":
                        if (nativePlayer.isActive()) nativePlayer.stop();
                        break;
                    case "focus_search":
                        if (!isOnHome && !nativePlayer.isActive()) {
                            webView.evaluateJavascript("window.__couchweb && window.__couchweb.focusSearch()", null);
                        }
                        break;
                    case "type_text": {
                        String text = cmd.optString("text", "");
                        boolean submit = cmd.optBoolean("submit", false);
                        if (!isOnHome && !nativePlayer.isActive() && !text.isEmpty()) {
                            String js = "window.__couchweb && window.__couchweb.typeText("
                                    + JSONObject.quote(text) + "," + submit + ")";
                            webView.evaluateJavascript(js, val -> {
                                if (val == null || val.contains("none") || val.equals("null")) {
                                    dispatchTextFallback(text, submit);
                                }
                            });
                        }
                        break;
                    }
                    case "clear_input":
                        if (!isOnHome) {
                            webView.evaluateJavascript("window.__couchweb && window.__couchweb.clearInput()", null);
                        }
                        break;
                    case "key": {
                        String k = cmd.optString("key", "");
                        if (nativePlayer.isActive()) {
                            if ("enter".equals(k) || "space".equals(k)) nativePlayer.togglePlayPause();
                            else if ("left".equals(k)) nativePlayer.seekBy(-10000);
                            else if ("right".equals(k)) nativePlayer.seekBy(10000);
                            else if ("back".equals(k)) nativePlayer.stop();
                            break;
                        }
                        if ("up".equals(k)) dispatchKeyCode(KeyEvent.KEYCODE_DPAD_UP);
                        else if ("down".equals(k)) dispatchKeyCode(KeyEvent.KEYCODE_DPAD_DOWN);
                        else if ("left".equals(k)) dispatchKeyCode(KeyEvent.KEYCODE_DPAD_LEFT);
                        else if ("right".equals(k)) dispatchKeyCode(KeyEvent.KEYCODE_DPAD_RIGHT);
                        else if ("enter".equals(k)) dispatchKeyCode(KeyEvent.KEYCODE_DPAD_CENTER);
                        else if ("back".equals(k)) handleBackAction();
                        else if ("backspace".equals(k)) dispatchKeyCode(KeyEvent.KEYCODE_DEL);
                        else if ("space".equals(k)) dispatchKeyCode(KeyEvent.KEYCODE_SPACE);
                        break;
                    }
                    case "volume": {
                        String dir = cmd.optString("dir", "");
                        if (audioManager != null) {
                            if ("set".equals(dir) && cmd.has("value")) {
                                int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                                int level = Math.max(0, Math.min(max, cmd.optInt("value", 0)));
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI);
                            } else if ("up".equals(dir)) {
                                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                                        AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                            } else if ("down".equals(dir)) {
                                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                                        AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                            } else if ("mute".equals(dir)) {
                                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                                        AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
                            }
                        }
                        scheduleBroadcast();
                        break;
                    }
                    case "shield": {
                        if (cmd.has("enabled")) {
                            adBlocker.shieldEnabled = cmd.optBoolean("enabled", true);
                            webView.evaluateJavascript("window.__couchwebShield=" + adBlocker.shieldEnabled + ";", null);
                        }
                        if (cmd.has("redirectGuard")) {
                            adBlocker.redirectGuardEnabled = cmd.optBoolean("redirectGuard", true);
                        }
                        if (cmd.optBoolean("allowLastRedirect", false) && !adBlocker.lastBlockedRedirect.isEmpty()) {
                            navigateTo(adBlocker.lastBlockedRedirect);
                        }
                        scheduleBroadcast();
                        break;
                    }
                    case "turbo": {
                        turboMode = cmd.optBoolean("enabled", true);
                        prefs.edit().putBoolean("turbo_mode", turboMode).apply();
                        webView.evaluateJavascript(
                                "window.__couchwebTurbo=" + turboMode
                                        + ";window.__couchweb && window.__couchweb.applyTurbo();", null);
                        scheduleBroadcast();
                        break;
                    }
                    case "cursor_speed": {
                        float sp = (float) cmd.optDouble("value", 1.0);
                        cursorController.setSpeedMultiplier(sp);
                        prefs.edit().putFloat("cursor_speed", cursorController.getSpeedMultiplier()).apply();
                        scheduleBroadcast();
                        break;
                    }
                    case "ua": {
                        desktopMode = !"mobile".equals(cmd.optString("mode", "desktop"));
                        webView.getSettings().setUserAgentString(desktopMode ? DESKTOP_UA : MOBILE_UA);
                        if (!isOnHome) webView.reload();
                        scheduleBroadcast();
                        break;
                    }
                    case "bookmark_add":
                        bookmarkStore.addBookmark(cmd.optString("name", ""), cmd.optString("url", ""));
                        refreshHomeBookmarks();
                        scheduleBroadcast();
                        break;
                    case "bookmark_delete":
                        bookmarkStore.deleteBookmark(cmd.optString("id", cmd.optString("url", "")));
                        refreshHomeBookmarks();
                        scheduleBroadcast();
                        break;
                    case "bookmark_pin_current":
                        if (!isOnHome && currentUrl != null && currentUrl.startsWith("http")) {
                            bookmarkStore.addBookmark(currentTitle, currentUrl);
                            refreshHomeBookmarks();
                            scheduleBroadcast();
                        }
                        break;
                    case "launch_app":
                        launchTvApp(cmd.optString("package", ""));
                        break;
                }
            });
        } catch (Exception ignored) {
        }
    }

    private void handleBackAction() {
        if (nativePlayer != null && nativePlayer.isActive()) {
            nativePlayer.stop();
        } else if (customFullscreenView != null) {
            exitCustomFullscreen();
        } else if (!isOnHome && webView.canGoBack()) {
            webView.goBack();
        } else if (!isOnHome) {
            showHome();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (nativePlayer != null && nativePlayer.isActive() && event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_SPACE) {
                nativePlayer.togglePlayPause();
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                nativePlayer.seekBy(10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                nativePlayer.seekBy(-10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_BACK) {
                nativePlayer.stop();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if ((nativePlayer != null && nativePlayer.isActive()) || customFullscreenView != null || !isOnHome) {
            handleBackAction();
        } else {
            super.onBackPressed();
        }
    }

    private void launchTvApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        try {
            PackageManager pm = getPackageManager();
            Intent intent = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (intent == null) intent = pm.getLaunchIntentForPackage(pkg);
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            }
        } catch (Exception ignored) {
        }
    }

    private synchronized JSONArray getInstalledTvApps() {
        if (cachedTvApps != null) return cachedTvApps;
        JSONArray arr = new JSONArray();
        try {
            PackageManager pm = getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN);
            query.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
            List<ResolveInfo> list = pm.queryIntentActivities(query, 0);
            Collections.sort(list, (a, b) -> String.valueOf(a.loadLabel(pm))
                    .compareToIgnoreCase(String.valueOf(b.loadLabel(pm))));
            Set<String> seen = new HashSet<>();
            for (ResolveInfo ri : list) {
                String pkg = ri.activityInfo.packageName;
                if (getPackageName().equals(pkg) || !seen.add(pkg)) continue;
                JSONObject o = new JSONObject();
                o.put("name", String.valueOf(ri.loadLabel(pm)));
                o.put("package", pkg);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        cachedTvApps = arr;
        return arr;
    }

    @Override
    public String getStateJson() {
        try {
            JSONObject s = new JSONObject();
            s.put("type", "state");
            s.put("isOnHome", isOnHome);
            s.put("url", currentUrl);
            s.put("title", currentTitle);
            s.put("progress", loadProgress);
            s.put("fullscreen", customFullscreenView != null || (nativePlayer != null && nativePlayer.isActive()));
            s.put("desktopMode", desktopMode);
            s.put("turboMode", turboMode);
            s.put("cursorSpeed", cursorController != null ? cursorController.getSpeedMultiplier() : 1.0f);

            boolean natActive = nativePlayer != null && nativePlayer.isActive();
            s.put("nativeActive", natActive);
            s.put("detectedStream", detectedStreamUrl != null && !detectedStreamUrl.isEmpty());
            if (natActive) {
                s.put("videoActive", true);
                s.put("videoPlaying", nativePlayer.isPlaying());
                s.put("videoPosMs", nativePlayer.getPositionMs());
                s.put("videoDurMs", nativePlayer.getDurationMs());
            } else {
                s.put("videoActive", webVideoHas && webVideoDurMs > 0);
                s.put("videoPlaying", webVideoPlaying);
                s.put("videoPosMs", webVideoPosMs);
                s.put("videoDurMs", webVideoDurMs);
            }

            s.put("shieldEnabled", adBlocker.shieldEnabled);
            s.put("redirectGuardEnabled", adBlocker.redirectGuardEnabled);
            s.put("blockedTotal", adBlocker.getTotalBlocked());
            s.put("blockedAds", adBlocker.blockedAds.get());
            s.put("blockedPopups", adBlocker.blockedPopups.get());
            s.put("blockedRedirects", adBlocker.blockedRedirects.get());
            s.put("blockedOverlays", adBlocker.blockedOverlays.get());
            s.put("lastBlockedRedirect", adBlocker.lastBlockedRedirect);
            s.put("bookmarks", bookmarkStore.getBookmarks());
            s.put("history", bookmarkStore.getHistory());
            s.put("apps", getInstalledTvApps());
            if (audioManager != null) {
                s.put("volume", audioManager.getStreamVolume(AudioManager.STREAM_MUSIC));
                s.put("maxVolume", audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                s.put("muted", audioManager.isStreamMute(AudioManager.STREAM_MUSIC));
            }
            return s.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    @Override
    public void onClientCountChanged(int count) {
        connectedPhones = count;
        mainHandler.post(this::refreshHomeConnectionInfo);
    }

    private void scheduleBroadcast() {
        mainHandler.removeCallbacks(broadcastDebounced);
        mainHandler.postDelayed(broadcastDebounced, 80);
    }

    private void broadcastStateNow() {
        if (remoteServer != null) {
            remoteServer.broadcast(getStateJson());
        }
    }

    private void sendEventToPhones(String event, String detail) {
        if (remoteServer == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("type", "event");
            o.put("event", event);
            o.put("detail", detail);
            remoteServer.broadcast(o.toString());
        } catch (Exception ignored) {
        }
    }

    private String getLocalIpAddress() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }

    private String loadAssetText(String name) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(getAssets().open(name)))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
