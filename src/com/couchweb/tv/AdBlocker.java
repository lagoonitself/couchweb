package com.couchweb.tv;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public class AdBlocker {
    private final Set<String> blockedDomains = new HashSet<>();
    private final Set<String> searchEngineDomains = new HashSet<>(Arrays.asList(
            "google.com", "duckduckgo.com", "bing.com", "yahoo.com", "ecosia.org", "brave.com"
    ));
    private final Set<String> twoPartTlds = new HashSet<>(Arrays.asList(
            "co.uk", "org.uk", "co.in", "com.au", "co.jp", "com.br", "co.nz", "co.kr", "com.mx", "com.sg"
    ));

    public volatile boolean shieldEnabled = true;
    public volatile boolean redirectGuardEnabled = true;
    public volatile String currentRootDomain = "";
    public volatile String lastBlockedRedirect = "";

    public final AtomicInteger blockedAds = new AtomicInteger(0);
    public final AtomicInteger blockedPopups = new AtomicInteger(0);
    public final AtomicInteger blockedRedirects = new AtomicInteger(0);
    public final AtomicInteger blockedOverlays = new AtomicInteger(0);

    public AdBlocker(Context context) {
        loadBlocklist(context);
    }

    private void loadBlocklist(Context context) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.getAssets().open("blocklist.txt")))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim().toLowerCase(Locale.US);
                if (line.isEmpty() || line.startsWith("#")) continue;
                int slash = line.indexOf('/');
                if (slash > 0) line = line.substring(0, slash);
                blockedDomains.add(line);
            }
        } catch (Exception ignored) {
        }
    }

    public int getTotalBlocked() {
        return blockedAds.get() + blockedPopups.get() + blockedRedirects.get() + blockedOverlays.get();
    }

    public boolean isBlockedDomain(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(Locale.US);
        if (h.startsWith("www.")) h = h.substring(4);
        if (blockedDomains.contains(h)) return true;
        int dot = h.indexOf('.');
        while (dot > 0) {
            h = h.substring(dot + 1);
            if (blockedDomains.contains(h)) return true;
            dot = h.indexOf('.');
        }
        return false;
    }

    public boolean shouldBlockRequest(Uri uri) {
        if (!shieldEnabled || uri == null) return false;
        String host = uri.getHost();
        if (host == null) return false;
        if (isBlockedDomain(host)) {
            blockedAds.incrementAndGet();
            return true;
        }
        String lower = uri.toString().toLowerCase(Locale.US);
        if (isMediaUrl(lower)) return false;
        if (lower.contains("/popunder") || lower.contains("popunder.js")
                || lower.contains("/pagead/") || lower.contains("/adserver")
                || lower.contains("vast.xml") || lower.contains("ima3.js")
                || lower.contains("prebid.js") || lower.contains("pubads_impl")
                || lower.contains("/ads/js/") || lower.contains("ad_status.js")) {
            blockedAds.incrementAndGet();
            return true;
        }
        return false;
    }

    private boolean isMediaUrl(String lowerUrl) {
        int q = lowerUrl.indexOf('?');
        String path = q >= 0 ? lowerUrl.substring(0, q) : lowerUrl;
        return path.endsWith(".m3u8") || path.endsWith(".ts") || path.endsWith(".mp4")
                || path.endsWith(".m4s") || path.endsWith(".webm") || path.endsWith(".vtt")
                || path.endsWith(".srt") || path.endsWith(".key") || path.endsWith(".mpd");
    }

    public boolean isPlayableStreamUrl(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            return false;
        }
        String host = uri.getHost();
        if (host == null || isBlockedDomain(host)) return false;
        String lower = uri.toString().toLowerCase(Locale.US);
        int q = lower.indexOf('?');
        String path = q >= 0 ? lower.substring(0, q) : lower;
        if (path.endsWith(".m3u8")) {
            // Skip tiny ad/bumper playlists
            return !lower.contains("/ad/") && !lower.contains("preroll") && !lower.contains("doubleclick");
        }
        if (path.endsWith(".mp4") || path.endsWith(".mkv")) {
            // Skip short UI preview/hover videos or tiny GIF-like mp4s
            return !lower.contains("preview") && !lower.contains("trailer")
                    && !lower.contains("thumb") && !lower.contains("sprite")
                    && !lower.contains("avatar") && !lower.contains("banner");
        }
        return false;
    }

    public boolean shouldBlockMainFrameRedirect(Uri targetUri, boolean isServerRedirect) {
        if (!shieldEnabled || targetUri == null) return false;
        String scheme = targetUri.getScheme();
        if (scheme == null) return false;
        if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) {
            blockedRedirects.incrementAndGet();
            return true;
        }

        String targetHost = targetUri.getHost();
        String lowerUrl = targetUri.toString().toLowerCase(Locale.US);
        if (isBlockedDomain(targetHost) || isSpamRedirectUrl(lowerUrl)) {
            lastBlockedRedirect = targetUri.toString();
            blockedRedirects.incrementAndGet();
            return true;
        }

        if (!redirectGuardEnabled) return false;
        String targetRoot = getRootDomain(targetHost);
        if (currentRootDomain == null || currentRootDomain.isEmpty() || targetRoot.isEmpty()) {
            return false;
        }
        // Allow following links out of search engines (e.g. Google results)
        if (!isServerRedirect && searchEngineDomains.contains(currentRootDomain)) {
            return false;
        }
        // Allow same root domain (subdomains, /home redirects on same domain)
        if (currentRootDomain.equals(targetRoot)) {
            return false;
        }
        // Allow OAuth/login/challenge providers
        if (targetRoot.equals("google.com") || targetRoot.equals("cloudflare.com")) {
            return false;
        }
        lastBlockedRedirect = targetUri.toString();
        blockedRedirects.incrementAndGet();
        return true;
    }

    private boolean isSpamRedirectUrl(String lowerUrl) {
        return lowerUrl.contains("subid1=") || lowerUrl.contains("subid2=")
                || lowerUrl.contains("clickid=") || lowerUrl.contains("zoneid=")
                || lowerUrl.contains("aff_id=") || lowerUrl.contains("popunder");
    }

    public String getRootDomain(String host) {
        if (host == null || host.isEmpty()) return "";
        String h = host.toLowerCase(Locale.US);
        if (h.startsWith("www.")) h = h.substring(4);
        String[] parts = h.split("\\.");
        if (parts.length <= 2) return h;
        String lastTwo = parts[parts.length - 2] + "." + parts[parts.length - 1];
        if (twoPartTlds.contains(lastTwo) && parts.length >= 3) {
            return parts[parts.length - 3] + "." + lastTwo;
        }
        return lastTwo;
    }

    public WebResourceResponse emptyResponse() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse(
                "text/plain", "utf-8", 200, "OK", headers,
                new ByteArrayInputStream(new byte[0])
        );
    }
}
