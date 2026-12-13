package com.freedooom.tv;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Detects live streaming URLs (.m3u8/.mpd/.mp4 and proxy HLS) and inspects playlists for resolution and audio languages. */
final class StreamSniffer {
    private static final Pattern STREAM_EXT = Pattern.compile(
        "(?i)(?:\\.(?:m3u8|mpd|mp4|mkv|webm)(?:[?#].*)?$|[?&](?:type|format|mime)=(?:m3u8|hls|mp4|dash)\\b|/master\\.txt(?:[?#].*)?$|/index-[^/]+\\.m3u8)");
    private static final Pattern PROXY_STREAM_URL = Pattern.compile(
        "(?i)(?:/api/c\\?[^#]*\\bone=1\\b|/proxy\\?u=[a-z0-9_\\-]{20,}|/(?:hls|m3u8|playlist|manifest)(?:/|\\?|$))");
    private static final Pattern SUBTITLE_EXT = Pattern.compile(
        "(?i)(?:\\.(?:vtt|srt)(?:[?#].*)?$|[?&](?:format|type)=(?:vtt|srt)\\b)");
    private static final Pattern SUB_NOISE = Pattern.compile(
        "(?i)(?:thumb|thumbnail|sprite|storyboard|preview|chapters?|bif|doubleclick|analytics)");
    private static final Pattern NOISE_URL = Pattern.compile(
        "(?i)(?:doubleclick|googlesyndication|googleadservices|adsystem|adservice|analytics|telemetry|beacon|pixel|1x1|" +
        "thumb|thumbnail|sprite|storyboard|preview|trailer|teaser|poster|banner|logo|intro-ad|preroll|vast|vmap|imasdk|" +
        "\\.ts(?:[?#].*)?$|\\.m4s(?:[?#].*)?$|\\.vtt(?:[?#].*)?$|\\.srt(?:[?#].*)?$|\\.jpg|\\.png|\\.webp|\\.gif|\\.woff|\\.css|\\.js(?:[?#].*)?$)");
    private static final Pattern RES_RE = Pattern.compile("RESOLUTION=\\d+x(\\d+)");
    private static final Pattern BANDWIDTH_RE = Pattern.compile("BANDWIDTH=(\\d+)");
    private static final Pattern MEDIA_RE = Pattern.compile("#EXT-X-MEDIA:([^\r\n]+)");
    private static final Pattern ATTR_RE = Pattern.compile("([A-Z0-9-]+)=(?:\"([^\"]*)\"|([^,\r\n]*))");
    private static final Pattern URL_HEIGHT_RE = Pattern.compile("(?i)(?:^|[^0-9])(2160|1440|1080|720|540|480|360)p(?:[^a-z0-9]|$)");

    private static final Map<String, String[]> LANG_CODES = new LinkedHashMap<>();
    static {
        LANG_CODES.put("Telugu", new String[]{"te", "tel", "telugu"});
        LANG_CODES.put("Tamil", new String[]{"ta", "tam", "tamil"});
        LANG_CODES.put("Hindi", new String[]{"hi", "hin", "hindi"});
        LANG_CODES.put("Malayalam", new String[]{"ml", "mal", "malayalam"});
        LANG_CODES.put("Kannada", new String[]{"kn", "kan", "kannada"});
        LANG_CODES.put("Marathi", new String[]{"mr", "mar", "marathi"});
        LANG_CODES.put("Punjabi", new String[]{"pa", "pan", "punjabi"});
        LANG_CODES.put("Bengali", new String[]{"bn", "ben", "bengali"});
        LANG_CODES.put("English", new String[]{"en", "eng", "english"});
        LANG_CODES.put("Korean", new String[]{"ko", "kor", "korean"});
        LANG_CODES.put("Japanese", new String[]{"ja", "jpn", "japanese"});
        LANG_CODES.put("Spanish", new String[]{"es", "spa", "spanish"});
        LANG_CODES.put("French", new String[]{"fr", "fra", "fre", "french"});
    }

    static final class StreamInfo {
        final String url;
        final Map<String, String> headers;
        final int maxHeight;
        final long maxBandwidth;
        final boolean masterPlaylist;
        final List<String> audioLanguages;
        final List<String> subtitleLanguages;
        final String siteName;
        final String pageUrl;
        final boolean hls;

        StreamInfo(String url, Map<String, String> headers, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages) {
            this(url, headers, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages, "", "", isHls(url));
        }

        StreamInfo(String url, Map<String, String> headers, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls) {
            this.url = url;
            this.headers = headers;
            this.maxHeight = maxHeight;
            this.maxBandwidth = maxBandwidth;
            this.masterPlaylist = masterPlaylist;
            this.audioLanguages = audioLanguages;
            this.subtitleLanguages = subtitleLanguages;
            this.siteName = siteName != null ? siteName : "";
            this.pageUrl = pageUrl != null ? pageUrl : "";
            this.hls = hls;
        }

        StreamInfo withSite(String site, String page) {
            return new StreamInfo(url, headers, maxHeight, maxBandwidth, masterPlaylist,
                audioLanguages, subtitleLanguages, site, page, hls);
        }

        boolean is4K() {
            return maxHeight >= 2000;
        }

        boolean hasAudioLanguage(String preferredLanguage) {
            if (preferredLanguage == null || preferredLanguage.isEmpty() || "Original".equalsIgnoreCase(preferredLanguage)) {
                return false;
            }
            for (String lang : audioLanguages) {
                if (matchesLanguage(lang, preferredLanguage)) return true;
            }
            return false;
        }

        int score(String preferredLanguage) {
            int s = maxHeight > 0 ? maxHeight : 480;
            if (masterPlaylist) s += 500;
            if (hasAudioLanguage(preferredLanguage)) s += 10000;
            if (maxBandwidth > 0) s += (int) Math.min(400, maxBandwidth / 50000L);
            return s;
        }

        String qualityLabel() {
            if (maxHeight >= 2000) return "4K";
            if (maxHeight >= 1400) return "1440p";
            if (maxHeight >= 1000) return "1080p";
            if (maxHeight >= 700) return "720p";
            if (maxHeight > 0) return maxHeight + "p";
            return "HD";
        }

        String displayBadge(String preferredLanguage) {
            StringBuilder sb = new StringBuilder();
            if (!siteName.isEmpty()) sb.append(siteName);
            String q = qualityLabel();
            if (maxHeight > 0 || sb.length() == 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(q);
            }
            if (hasAudioLanguage(preferredLanguage)) {
                sb.append(" · ").append(preferredLanguage);
            } else if (!audioLanguages.isEmpty() && audioLanguages.size() == 1) {
                String only = audioLanguages.get(0);
                if (only != null && !only.isEmpty() && !"und".equalsIgnoreCase(only)) {
                    sb.append(" · ").append(only);
                }
            }
            return sb.toString();
        }
    }

    static final class SubtitleTrack {
        final String url;
        final String language;
        final String label;
        final String mimeType;

        SubtitleTrack(String url, String language, String label, String mimeType) {
            this.url = url;
            this.language = language;
            this.label = label;
            this.mimeType = mimeType;
        }
    }

    static Map<String, String> normalizeHeaders(Map<String, String> reqHeaders, String fallbackReferer,
                                                String fallbackUserAgent, String cookie) {
        Map<String, String> out = new LinkedHashMap<>();
        if (reqHeaders != null) {
            for (Map.Entry<String, String> e : reqHeaders.entrySet()) {
                if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                String k = e.getKey().toLowerCase(Locale.ROOT);
                if ("referer".equals(k)) out.put("Referer", e.getValue());
                else if ("origin".equals(k)) out.put("Origin", e.getValue());
                else if ("user-agent".equals(k)) out.put("User-Agent", e.getValue());
                else if ("accept".equals(k)) out.put("Accept", e.getValue());
            }
        }
        if (!out.containsKey("Referer") && fallbackReferer != null && !fallbackReferer.isEmpty()) {
            out.put("Referer", fallbackReferer);
        }
        if (!out.containsKey("User-Agent") && fallbackUserAgent != null && !fallbackUserAgent.isEmpty()) {
            out.put("User-Agent", fallbackUserAgent);
        }
        if (cookie != null && !cookie.isEmpty()) {
            out.put("Cookie", cookie);
        }
        return out;
    }

    static int inferHeightFromUrl(String url) {
        if (url == null) return 0;
        Matcher m = URL_HEIGHT_RE.matcher(url);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.matches(".*(?:^|[^a-z0-9])(4k|uhd)(?:[^a-z0-9]|$).*")) return 2160;
        return 0;
    }

    private static String inferLanguageFromUrl(String url) {
        if (url == null) return null;
        String lower = url.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String[]> entry : LANG_CODES.entrySet()) {
            String fullName = entry.getValue()[entry.getValue().length - 1];
            if (lower.matches(".*(?:[/_\\-.=&?]|%20)" + Pattern.quote(fullName) + "(?:[/_\\-.=&?#]|%20|$).*")) {
                return entry.getKey();
            }
        }
        return null;
    }

    static boolean isSubtitleCandidate(String url) {
        if (url == null || url.length() < 10) return false;
        if (!url.startsWith("https://") && !url.startsWith("http://")) return false;
        if (SUB_NOISE.matcher(url).find()) return false;
        return SUBTITLE_EXT.matcher(url).find();
    }

    static SubtitleTrack parseSubtitleUrl(String url) {
        if (!isSubtitleCandidate(url)) return null;
        String lower = url.toLowerCase(Locale.ROOT);
        String mime = lower.contains(".srt") || lower.contains("=srt")
            ? "application/x-subrip" : "text/vtt";
        String detectedName = "Subtitles";
        String detectedCode = "und";
        for (Map.Entry<String, String[]> entry : LANG_CODES.entrySet()) {
            String name = entry.getKey();
            String[] aliases = entry.getValue();
            for (String alias : aliases) {
                if (lower.matches(".*(?:[/_\\-.=&?]|%20)" + Pattern.quote(alias) + "(?:[/_\\-.=&?#]|%20|$).*")) {
                    detectedName = name;
                    detectedCode = aliases[0];
                    break;
                }
            }
            if (!"und".equals(detectedCode)) break;
        }
        return new SubtitleTrack(url, detectedCode, detectedName, mime);
    }

    static boolean isStreamCandidate(String url) {
        if (url == null || url.length() < 12) return false;
        if (!url.startsWith("https://") && !url.startsWith("http://")) return false;
        if (NOISE_URL.matcher(url).find()) return false;
        return STREAM_EXT.matcher(url).find() || PROXY_STREAM_URL.matcher(url).find();
    }

    static boolean isProxyStreamUrl(String url) {
        return url != null && PROXY_STREAM_URL.matcher(url).find();
    }

    /** Returns byte offset of real MPEG-TS (0x47 every 188B) or fMP4 box after a fake PNG/GIF/JPEG/BMP header, else 0. */
    static int findDisguisedMediaOffset(byte[] data, int len) {
        if (data == null || len < 16) return 0;
        boolean fakeImage =
            (len >= 8 && data[0] == (byte) 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47
                && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A)
            || (len >= 6 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8'
                && (data[4] == '7' || data[4] == '9') && data[5] == 'a')
            || (len >= 3 && data[0] == (byte) 0xFF && data[1] == (byte) 0xD8 && data[2] == (byte) 0xFF)
            || (len >= 2 && data[0] == 'B' && data[1] == 'M');
        if (!fakeImage) return 0;
        int maxTs = Math.min(len - 377, 1536);
        for (int i = 1; i <= maxTs; i++) {
            if (data[i] == 0x47 && data[i + 188] == 0x47 && data[i + 376] == 0x47) return i;
        }
        int maxShortTs = Math.min(len - 189, 1536);
        for (int i = 1; i <= maxShortTs; i++) {
            if (data[i] == 0x47 && data[i + 188] == 0x47) return i;
        }
        int maxBox = Math.min(len - 8, 1536);
        for (int i = 4; i <= maxBox; i++) {
            boolean box = (data[i] == 'f' && data[i + 1] == 't' && data[i + 2] == 'y' && data[i + 3] == 'p')
                || (data[i] == 's' && data[i + 1] == 't' && data[i + 2] == 'y' && data[i + 3] == 'p')
                || (data[i] == 'm' && data[i + 1] == 'o' && data[i + 2] == 'o' && data[i + 3] == 'f');
            if (box) return i - 4;
        }
        return 0;
    }

    static boolean isNoiseUrl(String url) {
        return url == null || url.length() < 12 || NOISE_URL.matcher(url).find();
    }

    static boolean isHls(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains(".m3u8") || lower.contains("=m3u8") || lower.contains("=hls") || PROXY_STREAM_URL.matcher(url).find();
    }

    static String isoCode(String preferredLanguage) {
        if (preferredLanguage == null) return null;
        String[] aliases = LANG_CODES.get(preferredLanguage);
        if (aliases != null && aliases.length > 0) return aliases[0];
        String norm = preferredLanguage.trim().toLowerCase(Locale.ROOT);
        for (String[] entry : LANG_CODES.values()) {
            for (String alias : entry) {
                if (alias.equals(norm)) return entry[0];
            }
        }
        return null;
    }

    static boolean matchesLanguage(String candidate, String preferredLanguage) {
        if (candidate == null || preferredLanguage == null) return false;
        String norm = candidate.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty() || "und".equals(norm)) return false;
        String[] aliases = LANG_CODES.get(preferredLanguage);
        if (aliases == null) {
            return norm.contains(preferredLanguage.trim().toLowerCase(Locale.ROOT));
        }
        for (String alias : aliases) {
            if (norm.equals(alias) || norm.startsWith(alias + "-") || norm.startsWith(alias + "_")
                    || norm.contains(" " + alias) || norm.startsWith(alias + " ") || norm.contains(aliases[aliases.length - 1])) {
                return true;
            }
        }
        return false;
    }

    static StreamInfo parsePlaylist(String url, Map<String, String> headers, String text) {
        if (text == null || !text.contains("#EXTM3U")) return null;
        boolean master = text.contains("#EXT-X-STREAM-INF");
        int maxH = 0;
        long maxBw = 0;
        Matcher rm = RES_RE.matcher(text);
        while (rm.find()) {
            try { maxH = Math.max(maxH, Integer.parseInt(rm.group(1))); } catch (NumberFormatException ignored) {}
        }
        if (maxH == 0) {
            maxH = inferHeightFromUrl(url);
        }
        Matcher bm = BANDWIDTH_RE.matcher(text);
        while (bm.find()) {
            try { maxBw = Math.max(maxBw, Long.parseLong(bm.group(1))); } catch (NumberFormatException ignored) {}
        }
        Set<String> audio = new LinkedHashSet<>();
        Set<String> subs = new LinkedHashSet<>();
        Matcher mm = MEDIA_RE.matcher(text);
        while (mm.find()) {
            Map<String, String> attrs = parseAttrs(mm.group(1));
            String type = attrs.getOrDefault("TYPE", "");
            String lang = attrs.getOrDefault("LANGUAGE", "");
            String name = attrs.getOrDefault("NAME", "");
            String combined = (!name.isEmpty() && !lang.isEmpty() && !name.equalsIgnoreCase(lang))
                    ? (name + " (" + lang + ")")
                    : (!name.isEmpty() ? name : lang);
            if ("AUDIO".equalsIgnoreCase(type) && !combined.isEmpty()) audio.add(combined);
            else if ("SUBTITLES".equalsIgnoreCase(type) && !combined.isEmpty()) subs.add(combined);
        }
        if (audio.isEmpty()) {
            String hint = inferLanguageFromUrl(url);
            if (hint != null) audio.add(hint);
        }
        return new StreamInfo(url, headers, maxH, maxBw, master, new ArrayList<>(audio), new ArrayList<>(subs), "", "", true);
    }

    private static Map<String, String> parseAttrs(String line) {
        Map<String, String> map = new LinkedHashMap<>();
        Matcher m = ATTR_RE.matcher(line);
        while (m.find()) {
            String val = m.group(2) != null ? m.group(2) : (m.group(3) != null ? m.group(3) : "");
            map.put(m.group(1).toUpperCase(Locale.ROOT), val.trim());
        }
        return map;
    }

    static StreamInfo inspect(String url, Map<String, String> headers) {
        return inspect(url, headers, false);
    }

    /** Inspects an HLS playlist or verifies a direct stream URL without downloading the video. */
    static StreamInfo inspect(String url, Map<String, String> headers, boolean forceHls) {
        if (isNoiseUrl(url)) return null;
        Map<String, String> safeHeaders = headers != null ? new LinkedHashMap<>(headers) : Collections.emptyMap();
        boolean checkHls = forceHls || isHls(url);
        if (!checkHls) {
            int h = inferHeightFromUrl(url);
            List<String> audio = new ArrayList<>();
            String langHint = inferLanguageFromUrl(url);
            if (langHint != null) audio.add(langHint);
            return new StreamInfo(url, safeHeaders, h, 0, false, audio, Collections.emptyList(), "", "", false);
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setInstanceFollowRedirects(true);
            for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
                if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                    conn.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while (out.size() < 65536 && (n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                return parsePlaylist(url, safeHeaders, text);
            }
        } catch (IOException ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
