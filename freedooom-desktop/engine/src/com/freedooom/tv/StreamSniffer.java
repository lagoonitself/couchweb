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
        "(?:^|[/\\\\_-])(?:audio|sub|subs|subtitle|subtitles|caption|captions)(?:[_\\-.][^/]*)?\\.m3u8(?:[?#].*)?$|" +
        "\\.ts(?:[?#].*)?$|\\.m4s(?:[?#].*)?$|\\.vtt(?:[?#].*)?$|\\.srt(?:[?#].*)?$|\\.jpg|\\.png|\\.webp|\\.gif|\\.woff|\\.css|\\.js(?:[?#].*)?$)");
    private static final Pattern RES_RE = Pattern.compile("RESOLUTION=(\\d+)x(\\d+)");
    private static final Pattern BANDWIDTH_RE = Pattern.compile("BANDWIDTH=(\\d+)");
    private static final Pattern MEDIA_RE = Pattern.compile("#EXT-X-MEDIA:([^\r\n]+)");
    private static final Pattern ATTR_RE = Pattern.compile("([A-Z0-9-]+)=(?:\"([^\"]*)\"|([^,\r\n]*))");
    private static final Pattern URL_HEIGHT_RE = Pattern.compile("(?i)(?:^|[^0-9])(2160|1440|1080|720|540|480|360)p(?:[^a-z0-9]|$)");
    private static final Pattern SUB_SEGMENT_RE = Pattern.compile("(?i)\\.(?:vtt|srt)(?:[?#\\s]|$)");

    private static final Map<String, String[]> LANG_CODES = new LinkedHashMap<>();
    static {
        LANG_CODES.put("Telugu", new String[]{"te", "tel", "telugu", "తెలుగు"});
        LANG_CODES.put("Tamil", new String[]{"ta", "tam", "tamil", "தமிழ்"});
        LANG_CODES.put("Hindi", new String[]{"hi", "hin", "hindi", "हिन्दी", "हिंदी"});
        LANG_CODES.put("Malayalam", new String[]{"ml", "mal", "malayalam", "മലയാളം"});
        LANG_CODES.put("Kannada", new String[]{"kn", "kan", "kannada", "ಕನ್ನಡ"});
        LANG_CODES.put("Marathi", new String[]{"mr", "mar", "marathi", "मराठी"});
        LANG_CODES.put("Punjabi", new String[]{"pa", "pan", "punjabi", "ਪੰਜਾਬੀ"});
        LANG_CODES.put("Bengali", new String[]{"bn", "ben", "bangla", "bengali", "বাংলা"});
        LANG_CODES.put("English", new String[]{"en", "eng", "english"});
        LANG_CODES.put("Korean", new String[]{"ko", "kor", "korean", "한국어"});
        LANG_CODES.put("Japanese", new String[]{"ja", "jpn", "japanese", "日本語"});
        LANG_CODES.put("Spanish", new String[]{"es", "spa", "spanish", "español"});
        LANG_CODES.put("Portuguese", new String[]{"pt", "por", "portuguese", "português"});
        LANG_CODES.put("German", new String[]{"de", "deu", "ger", "german", "deutsch"});
        LANG_CODES.put("Italian", new String[]{"it", "ita", "italian", "italiano"});
        LANG_CODES.put("French", new String[]{"fr", "fra", "fre", "french", "français"});
    }

    enum AudioEvidence {
        CONFIRMED,
        UNVERIFIED,
        MISMATCH
    }

    static final class RankedResult {
        final List<StreamInfo> streams;
        final boolean languageFallback;
        final AudioEvidence topEvidence;
        final List<String> availableLanguages;

        RankedResult(List<StreamInfo> streams, boolean languageFallback) {
            this(streams, languageFallback, AudioEvidence.UNVERIFIED, Collections.emptyList());
        }

        RankedResult(List<StreamInfo> streams, boolean languageFallback,
                     AudioEvidence topEvidence, List<String> availableLanguages) {
            this.streams = streams;
            this.languageFallback = languageFallback;
            this.topEvidence = topEvidence;
            this.availableLanguages = availableLanguages;
        }
    }

    static final class StreamInfo {
        final String url;
        final Map<String, String> headers;
        final int maxWidth;
        final int maxHeight;
        final long maxBandwidth;
        final boolean masterPlaylist;
        final List<String> audioLanguages;
        final List<String> subtitleLanguages;
        final String siteName;
        final String pageUrl;
        final boolean hls;
        final boolean dash;
        final String providerId;
        final String releaseLabel;
        final long fileSizeBytes;
        final boolean containerVerifiedDims;
        final boolean seekable;

        StreamInfo(String url, Map<String, String> headers, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages) {
            this(url, headers, 0, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                "", "", isHls(url), isDash(url), "", "", 0L, false, isHls(url) || isDash(url) || !isKnownUnseekableUrl(url));
        }

        StreamInfo(String url, Map<String, String> headers, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls) {
            this(url, headers, 0, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                siteName, pageUrl, hls, isDash(url), "", "", 0L, false, hls || isDash(url) || !isKnownUnseekableUrl(url));
        }

        StreamInfo(String url, Map<String, String> headers, int maxWidth, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls) {
            this(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                siteName, pageUrl, hls, isDash(url), "", "", 0L, maxWidth > 0 && maxHeight > 0,
                hls || isDash(url) || !isKnownUnseekableUrl(url));
        }

        StreamInfo(String url, Map<String, String> headers, int maxWidth, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls, boolean dash,
                   String providerId, String releaseLabel, long fileSizeBytes) {
            this(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                siteName, pageUrl, hls, dash, providerId, releaseLabel, fileSizeBytes, maxWidth > 0 && maxHeight > 0,
                hls || dash || !isKnownUnseekableUrl(url));
        }

        StreamInfo(String url, Map<String, String> headers, int maxWidth, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls, boolean dash,
                   String providerId, String releaseLabel, long fileSizeBytes, boolean containerVerifiedDims) {
            this(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                siteName, pageUrl, hls, dash, providerId, releaseLabel, fileSizeBytes, containerVerifiedDims,
                hls || dash || !isKnownUnseekableUrl(url));
        }

        StreamInfo(String url, Map<String, String> headers, int maxWidth, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls, boolean dash,
                   String providerId, String releaseLabel, long fileSizeBytes, boolean containerVerifiedDims,
                   boolean seekable) {
            this.url = url;
            this.headers = headers != null ? headers : Collections.emptyMap();
            this.maxWidth = maxWidth;
            this.maxHeight = maxHeight;
            this.maxBandwidth = maxBandwidth;
            this.masterPlaylist = masterPlaylist;
            this.audioLanguages = audioLanguages != null ? audioLanguages : Collections.emptyList();
            this.subtitleLanguages = subtitleLanguages != null ? subtitleLanguages : Collections.emptyList();
            this.siteName = siteName != null ? siteName : "";
            this.pageUrl = pageUrl != null ? pageUrl : "";
            this.hls = hls;
            this.dash = dash;
            this.providerId = providerId != null ? providerId : "";
            this.releaseLabel = releaseLabel != null ? releaseLabel : "";
            this.fileSizeBytes = Math.max(0L, fileSizeBytes);
            this.containerVerifiedDims = containerVerifiedDims || (maxWidth > 0 && maxHeight > 0);
            this.seekable = seekable;
        }

        StreamInfo withSite(String site, String page) {
            return new StreamInfo(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist,
                audioLanguages, subtitleLanguages, site, page, hls, dash, providerId, releaseLabel, fileSizeBytes,
                containerVerifiedDims, seekable);
        }

        StreamInfo withProvider(String nextProviderId, String nextSiteName, String nextReleaseLabel, long nextSize) {
            return new StreamInfo(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist,
                audioLanguages, subtitleLanguages,
                nextSiteName != null && !nextSiteName.isEmpty() ? nextSiteName : siteName,
                pageUrl, hls, dash,
                nextProviderId != null && !nextProviderId.isEmpty() ? nextProviderId : providerId,
                nextReleaseLabel != null && !nextReleaseLabel.isEmpty() ? nextReleaseLabel : releaseLabel,
                nextSize > 0 ? nextSize : fileSizeBytes, containerVerifiedDims, seekable);
        }

        StreamInfo withHints(String langHint, int heightHint) {
            int newH = containerVerifiedDims ? maxHeight : Math.max(maxHeight, heightHint);
            List<String> langs = new ArrayList<>(audioLanguages);
            if (langHint != null && !langHint.isEmpty()) {
                for (String canonical : extractLanguagesFromText(langHint)) {
                    if (!hasAudioLanguage(canonical)) {
                        langs.add(canonical);
                    }
                }
            }
            if (newH == maxHeight && langs.size() == audioLanguages.size()) return this;
            return new StreamInfo(url, headers, maxWidth, newH, maxBandwidth, masterPlaylist,
                langs, subtitleLanguages, siteName, pageUrl, hls, dash, providerId, releaseLabel, fileSizeBytes,
                containerVerifiedDims, seekable);
        }

        /** Merges richer evidence (late audio tags, subtitles, resolution, provider metadata) for the same URL. */
        StreamInfo merge(StreamInfo other) {
            if (other == null) return this;
            Set<String> mergedAudio = new LinkedHashSet<>(audioLanguages);
            for (String a : other.audioLanguages) {
                if (a == null || a.trim().isEmpty()) continue;
                String canon = canonicalLanguage(a);
                boolean dup = false;
                if (canon != null) {
                    for (String ex : mergedAudio) {
                        if (canon.equals(canonicalLanguage(ex))) { dup = true; break; }
                    }
                }
                if (!dup) mergedAudio.add(a);
            }
            Set<String> mergedSubs = new LinkedHashSet<>(subtitleLanguages);
            mergedSubs.addAll(other.subtitleLanguages);
            Map<String, String> mergedHeaders = new LinkedHashMap<>(headers);
            for (Map.Entry<String, String> e : other.headers.entrySet()) {
                if (!mergedHeaders.containsKey(e.getKey()) && e.getValue() != null && !e.getValue().isEmpty()) {
                    mergedHeaders.put(e.getKey(), e.getValue());
                }
            }
            int w = maxWidth;
            int h = maxHeight;
            boolean verified = containerVerifiedDims;
            if (other.containerVerifiedDims && !containerVerifiedDims) {
                w = other.maxWidth;
                h = other.maxHeight;
                verified = true;
            } else if (other.containerVerifiedDims == containerVerifiedDims
                    && (other.effectiveHeight() > effectiveHeight()
                        || (other.effectiveHeight() == effectiveHeight() && other.maxWidth * (long) other.maxHeight > w * (long) h))) {
                w = other.maxWidth;
                h = other.maxHeight;
            }
            return new StreamInfo(
                url,
                mergedHeaders,
                w,
                h,
                Math.max(maxBandwidth, other.maxBandwidth),
                masterPlaylist || other.masterPlaylist,
                new ArrayList<>(mergedAudio),
                new ArrayList<>(mergedSubs),
                !siteName.isEmpty() ? siteName : other.siteName,
                !pageUrl.isEmpty() ? pageUrl : other.pageUrl,
                hls || other.hls,
                dash || other.dash,
                !providerId.isEmpty() ? providerId : other.providerId,
                !releaseLabel.isEmpty() ? releaseLabel : other.releaseLabel,
                Math.max(fileSizeBytes, other.fileSizeBytes),
                verified,
                (hls || dash || other.hls || other.dash) || (seekable && other.seekable)
            );
        }

        int effectiveHeight() {
            return StreamSniffer.effectiveHeight(maxWidth, maxHeight);
        }

        boolean is4K() {
            return effectiveHeight() >= 2000;
        }

        /** True only when real container (MKV/MP4) or HLS manifest dimensions confirmed >= 4K (not just a filename guess). */
        boolean isVerified4K() {
            return is4K() && containerVerifiedDims;
        }

        boolean hasConfirmedCanonicalAudio() {
            for (String a : audioLanguages) {
                if (canonicalLanguage(a) != null) return true;
            }
            return false;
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

        boolean isWrongDub(String originalLanguage) {
            String orig = canonicalLanguage(originalLanguage);
            if (orig == null) return false;
            if (hasAudioLanguage(orig)) return false;
            for (String a : audioLanguages) {
                String canon = canonicalLanguage(a);
                if (canon != null && !canon.equals(orig)) return true;
            }
            return false;
        }

        AudioEvidence audioEvidence(String preferredLanguage, String originalLanguage) {
            boolean wantsSpecific = preferredLanguage != null && !preferredLanguage.isEmpty()
                && !"Original".equalsIgnoreCase(preferredLanguage);
            if (wantsSpecific) {
                if (hasAudioLanguage(preferredLanguage)) return AudioEvidence.CONFIRMED;
                return hasConfirmedCanonicalAudio() ? AudioEvidence.MISMATCH : AudioEvidence.UNVERIFIED;
            }
            String orig = canonicalLanguage(originalLanguage);
            if (orig != null) {
                if (hasAudioLanguage(orig)) return AudioEvidence.CONFIRMED;
                return isWrongDub(orig) ? AudioEvidence.MISMATCH : AudioEvidence.UNVERIFIED;
            }
            return hasConfirmedCanonicalAudio() ? AudioEvidence.CONFIRMED : AudioEvidence.UNVERIFIED;
        }

        int score(String preferredLanguage) {
            return score(preferredLanguage, null);
        }

        int score(String preferredLanguage, String originalLanguage) {
            int effH = effectiveHeight();
            // Bound resolution points so unusual dimensions cannot defeat the audio and seek tiers.
            int s = Math.min(2160, effH > 0 ? effH : 480) * 12;
            if (containerVerifiedDims) s += 900;
            // Strongly prefer true container/manifest-verified 4K over unverified filename "4K" guesses
            if (isVerified4K()) s += 4000;
            // A playable HD copy with seeking beats even verified non-seekable UHD.
            // Keep the language bonus larger than the entire quality/seek spread.
            if (seekable) s += effH >= 720 ? 25000 : 1800;
            // Prefer a seekable R2 copy over a non-seekable verified copy at the same resolution.
            if (seekable && !hls && !dash && ParallelRangeFetcher.isR2(url)) s += 3000;
            if (masterPlaylist) s += 450;
            if (hls || dash) s += 150;
            if (maxBandwidth > 0) s += (int) Math.min(200, maxBandwidth / 100000L);
            // Prefer reasonable TV-streamable 4K/1080p encodes over massive 40GB+ raw remuxes when quality matches
            if (fileSizeBytes > 28_000_000_000L) s -= 400;
            boolean wantsSpecific = preferredLanguage != null && !preferredLanguage.isEmpty()
                && !"Original".equalsIgnoreCase(preferredLanguage);
            if (wantsSpecific) {
                if (hasAudioLanguage(preferredLanguage)) s += 100000;
                else if (hasAudioLanguage(originalLanguage)) s += 30000;
                else if (isWrongDub(originalLanguage) || hasConfirmedCanonicalAudio()) s -= 50000;
            } else {
                String orig = canonicalLanguage(originalLanguage);
                if (orig != null) {
                    if (hasAudioLanguage(orig)) s += 65000;
                    else if (isWrongDub(orig)) s -= 50000;
                }
            }
            return s;
        }

        String qualityLabel() {
            return StreamSniffer.qualityLabel(maxWidth, maxHeight);
        }

        String displayBadge(String preferredLanguage) {
            StringBuilder sb = new StringBuilder();
            if (!siteName.isEmpty()) sb.append(siteName);
            String q = qualityLabel();
            if (effectiveHeight() > 0 || sb.length() == 0) {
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
            } else if (audioLanguages.size() > 1) {
                sb.append(" · ").append(audioLanguages.size()).append(" audio");
            }
            sb.append(seekable ? " · Seekable" : " · No seek");
            return sb.toString();
        }
    }

    static boolean isKnownUnseekableUrl(String url) {
        if (url == null) return false;
        return url.toLowerCase(Locale.ROOT).contains("video-downloads.googleusercontent.com");
    }

    static int effectiveHeight(int width, int height) {
        if (width >= 3500 || height >= 2000) return Math.max(height, 2160);
        if ((width >= 2500 && height >= 1200) || height >= 1350) return Math.max(height, 1440);
        if (width >= 1800 || height >= 950) return Math.max(height, 1080);
        if (width >= 1200 || height >= 650) return Math.max(height, 720);
        return height;
    }

    static String qualityLabel(int width, int height) {
        int eff = effectiveHeight(width, height);
        if (eff >= 2000) return "4K";
        if (eff >= 1400) return "1440p";
        if (eff >= 1000) return "1080p";
        if (eff >= 700) return "720p";
        if (eff > 0) return eff + "p";
        return "HD";
    }

    static RankedResult rankStreams(List<StreamInfo> candidates, String preferredLanguage, String originalLanguage) {
        Map<String, StreamInfo> dedup = new LinkedHashMap<>();
        for (StreamInfo s : candidates) {
            if (s == null || s.url == null) continue;
            StreamInfo prev = dedup.get(s.url);
            dedup.put(s.url, prev == null ? s : prev.merge(s));
        }
        List<StreamInfo> list = new ArrayList<>(dedup.values());
        Set<String> avail = new LinkedHashSet<>();
        for (StreamInfo s : list) {
            for (String a : s.audioLanguages) {
                String canon = canonicalLanguage(a);
                if (canon != null) avail.add(canon);
            }
        }
        boolean wantsSpecific = preferredLanguage != null && !preferredLanguage.isEmpty()
            && !"Original".equalsIgnoreCase(preferredLanguage);
        boolean anyMatch = false;
        if (wantsSpecific) {
            for (StreamInfo s : list) {
                if (s.hasAudioLanguage(preferredLanguage)) {
                    anyMatch = true;
                    break;
                }
            }
        }
        boolean fallback = wantsSpecific && !anyMatch;
        String effectivePref = fallback ? "Original" : (preferredLanguage != null ? preferredLanguage : "Original");
        list.sort((a, b) -> Integer.compare(
            b.score(effectivePref, originalLanguage),
            a.score(effectivePref, originalLanguage)));
        AudioEvidence topEvidence = list.isEmpty()
            ? AudioEvidence.UNVERIFIED
            : list.get(0).audioEvidence(preferredLanguage, originalLanguage);
        return new RankedResult(list, fallback, topEvidence, new ArrayList<>(avail));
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
        return inferHeightFromText(url);
    }

    /** Extracts resolution height from a URL or Stremio stream label without mistaking "1080p DS4K" for 2160p. */
    static int inferHeightFromText(String text) {
        if (text == null || text.isEmpty()) return 0;
        int bestExplicit = 0;
        Matcher m = URL_HEIGHT_RE.matcher(text);
        while (m.find()) {
            try { bestExplicit = Math.max(bestExplicit, Integer.parseInt(m.group(1))); } catch (NumberFormatException ignored) {}
        }
        if (bestExplicit > 0) return bestExplicit;
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.matches("(?s).*(?:^|[^a-z0-9])(4k|uhd)(?:[^a-z0-9]|$).*")) return 2160;
        return 0;
    }

    /** Extracts all canonical languages mentioned as whole words in stream metadata or release names. */
    static List<String> extractLanguagesFromText(String text) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        String norm = text.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String[]> entry : LANG_CODES.entrySet()) {
            String canonical = entry.getKey();
            boolean matched = hasWord(norm, canonical.toLowerCase(Locale.ROOT));
            if (!matched) {
                for (String alias : entry.getValue()) {
                    // Require >=3 chars when scanning free-form release titles so 2-letter codes like "hi"/"en"/"pa" don't false-match
                    boolean exactOnly = alias.length() <= 2;
                    if (exactOnly ? norm.equals(alias) || norm.startsWith(alias + "-") || norm.startsWith(alias + "_")
                                  : hasWord(norm, alias)) {
                        matched = true;
                        break;
                    }
                }
            }
            if (matched && !out.contains(canonical)) out.add(canonical);
        }
        return out;
    }

    static boolean isDash(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains(".mpd") || lower.contains("=dash") || lower.contains("manifest.mpd");
    }

    /** Verifies whether initial response bytes + Content-Type represent real playable video/manifest media. */
    static boolean isPlayableDirectMedia(byte[] data, int len, String contentType) {
        String ctl = contentType != null ? contentType.toLowerCase(Locale.ROOT) : "";
        if (ctl.startsWith("text/html") || ctl.contains("application/json") || ctl.contains("text/javascript")) {
            return false;
        }
        if (len >= 7) {
            String head = new String(data, 0, Math.min(len, 64), StandardCharsets.ISO_8859_1).trim();
            if (head.startsWith("#EXTM3U")) return true;
            if (head.contains("<MPD")) return true;
            if (head.startsWith("<!DOCTYPE") || head.startsWith("<html") || head.startsWith("<HTML") || head.startsWith("{")) {
                return false;
            }
        }
        // Matroska / WebM EBML header: 1A 45 DF A3
        if (len >= 4 && data[0] == 0x1A && data[1] == 0x45 && data[2] == (byte) 0xDF && data[3] == (byte) 0xA3) {
            return true;
        }
        // MP4 / ISO BMFF box (ftyp / moov / moof / wide / mdat)
        if (len >= 8 && ((data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p')
                || (data[4] == 'm' && data[5] == 'o' && data[6] == 'o' && data[7] == 'v')
                || (data[4] == 'm' && data[5] == 'o' && data[6] == 'o' && data[7] == 'f')
                || (data[4] == 'w' && data[5] == 'i' && data[6] == 'd' && data[7] == 'e'))) {
            return true;
        }
        // MPEG-TS sync byte
        if (len >= 1 && data[0] == 0x47) return true;
        // Ogg
        if (len >= 4 && data[0] == 'O' && data[1] == 'g' && data[2] == 'g' && data[3] == 'S') return true;
        // Disguised media behind fake image prefix
        if (findDisguisedMediaOffset(data, len) > 0) return true;
        return ctl.startsWith("video/") || ctl.contains("mpegurl") || ctl.contains("dash+xml");
    }

    private static String inferLanguageFromUrl(String url) {
        if (url == null) return null;
        String lower = url.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String[]> entry : LANG_CODES.entrySet()) {
            for (String alias : entry.getValue()) {
                if (alias.length() < 4) continue;
                if (lower.matches(".*(?:[/_\\-.=&?]|%20)" + Pattern.quote(alias) + "(?:[/_\\-.=&?#]|%20|$).*")) {
                    return entry.getKey();
                }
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
        if (isNoiseUrl(url)) return false;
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
        if (url == null || url.length() < 12) return true;
        // PixelDrain is a file host. Continue checking its path for tracking pixels and ads.
        int start = url.startsWith("https://pixeldrain.dev/") || url.startsWith("https://pixeldrain.com/")
            ? url.indexOf('/', 8) : 0;
        return NOISE_URL.matcher(url).region(start, url.length()).find();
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

    static String canonicalLanguage(String raw) {
        if (raw == null) return null;
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty() || "und".equals(norm) || "original".equals(norm) || "default".equals(norm)) return null;
        for (Map.Entry<String, String[]> entry : LANG_CODES.entrySet()) {
            if (entry.getKey().toLowerCase(Locale.ROOT).equals(norm)) return entry.getKey();
            for (String alias : entry.getValue()) {
                if (hasWord(norm, alias)) return entry.getKey();
            }
        }
        return null;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean hasWord(String text, String word) {
        if (text == null || word == null || word.isEmpty()) return false;
        int from = 0;
        int wlen = word.length();
        int tlen = text.length();
        while (from <= tlen - wlen) {
            int idx = text.indexOf(word, from);
            if (idx < 0) return false;
            boolean leftOk = idx == 0 || !isAsciiLetter(text.charAt(idx - 1));
            int end = idx + wlen;
            boolean rightOk = end == tlen || !isAsciiLetter(text.charAt(end));
            if (leftOk && rightOk) return true;
            from = idx + 1;
        }
        return false;
    }

    static boolean matchesLanguage(String candidate, String preferredLanguage) {
        if (candidate == null || preferredLanguage == null) return false;
        String norm = candidate.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty() || "und".equals(norm)) return false;
        String canonicalPref = canonicalLanguage(preferredLanguage);
        String[] aliases = LANG_CODES.get(canonicalPref != null ? canonicalPref : preferredLanguage);
        if (aliases == null) {
            return hasWord(norm, preferredLanguage.trim().toLowerCase(Locale.ROOT));
        }
        for (String alias : aliases) {
            if (hasWord(norm, alias)) return true;
        }
        return false;
    }

    static StreamInfo parsePlaylist(String url, Map<String, String> headers, String text) {
        return parsePlaylist(url, headers, text, false);
    }

    static StreamInfo parsePlaylist(String url, Map<String, String> headers, String text, boolean allowDisguisedExtension) {
        if (text == null || !text.contains("#EXTM3U")) return null;
        if (!allowDisguisedExtension && isNoiseUrl(url)) return null;
        boolean master = text.contains("#EXT-X-STREAM-INF");
        if (!master && SUB_SEGMENT_RE.matcher(text).find()) return null;
        int maxW = 0;
        int maxH = 0;
        long maxBw = 0;
        Matcher rm = RES_RE.matcher(text);
        while (rm.find()) {
            try {
                int w = Integer.parseInt(rm.group(1));
                int h = Integer.parseInt(rm.group(2));
                if (effectiveHeight(w, h) > effectiveHeight(maxW, maxH)
                        || (effectiveHeight(w, h) == effectiveHeight(maxW, maxH) && w * (long) h > maxW * (long) maxH)) {
                    maxW = w;
                    maxH = h;
                }
            } catch (NumberFormatException ignored) {}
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
        return new StreamInfo(url, headers, maxW, maxH, maxBw, master, new ArrayList<>(audio), new ArrayList<>(subs), "", "", true);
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

    static final class HeadInfo {
        final int status;
        final String contentType;
        final String fileName;
        final long contentLength;

        HeadInfo(int status, String contentType, String fileName, long contentLength) {
            this.status = status;
            this.contentType = contentType != null ? contentType : "";
            this.fileName = fileName != null ? fileName : "";
            this.contentLength = Math.max(0L, contentLength);
        }
    }

    private static final Pattern CD_FILENAME_STAR_RE = Pattern.compile("(?i)filename\\*\\s*=\\s*(?:UTF-8''|utf-8'')([^;\\r\\n]+)");
    private static final Pattern CD_FILENAME_RE = Pattern.compile("(?i)filename\\s*=\\s*(?:\"([^\"]+)\"|([^;\\r\\n]+))");

    static String extractDispositionFilename(String header) {
        if (header == null || header.isEmpty()) return "";
        Matcher mStar = CD_FILENAME_STAR_RE.matcher(header);
        if (mStar.find()) {
            try {
                return java.net.URLDecoder.decode(mStar.group(1).trim(), "UTF-8");
            } catch (Exception ignored) {}
        }
        Matcher m = CD_FILENAME_RE.matcher(header);
        if (m.find()) {
            String v = m.group(1) != null ? m.group(1) : m.group(2);
            return v != null ? v.trim() : "";
        }
        return "";
    }

    // A CDN can serve the header with 206 and reject every later byte range.
    // Verify one independent read well beyond the header before advertising seeking.
    static boolean canReadOffset(String url, Map<String, String> headers, long length, int timeoutMs) {
        if (length <= 65536L || Thread.currentThread().isInterrupted()) return false;
        long offset = length / 2;
        long end = offset + 127;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() != null && header.getValue() != null)
                    conn.setRequestProperty(header.getKey(), header.getValue());
            }
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Range", "bytes=" + offset + "-" + end);
            if (conn.getResponseCode() != 206) return false;
            String expected = "bytes " + offset + "-" + end + "/" + length;
            if (!expected.equalsIgnoreCase(conn.getHeaderField("Content-Range"))) return false;
            try (InputStream in = conn.getInputStream()) {
                byte[] bytes = new byte[128];
                int read = 0;
                while (read < bytes.length) {
                    int n = in.read(bytes, read, bytes.length - read);
                    if (n <= 0) return false;
                    read += n;
                }
                return true;
            }
        } catch (IOException ignored) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static long parseHeaderContentLength(HttpURLConnection conn) {
        if (conn == null) return 0L;
        String cr = conn.getHeaderField("Content-Range");
        if (cr != null) {
            int slash = cr.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < cr.length()) {
                try {
                    long total = Long.parseLong(cr.substring(slash + 1).trim());
                    if (total > 0L) return total;
                } catch (NumberFormatException ignored) {}
            }
        }
        String cl = conn.getHeaderField("Content-Length");
        if (cl != null) {
            try {
                long v = Long.parseLong(cl.trim());
                if (v > 0L) return v;
            } catch (NumberFormatException ignored) {}
        }
        return 0L;
    }

    static HeadInfo probeHead(String url, Map<String, String> headers, int timeoutMs) {
        if (url == null || url.length() < 12) return null;
        Map<String, String> safeHeaders = headers != null ? new LinkedHashMap<>(headers) : Collections.emptyMap();
        HttpURLConnection conn = null;
        try {
            String currentUrl = url;
            for (int hop = 0; hop < 4; hop++) {
                conn = (HttpURLConnection) new URL(currentUrl).openConnection();
                conn.setRequestMethod("HEAD");
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setInstanceFollowRedirects(false);
                for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
                    if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                        conn.setRequestProperty(entry.getKey(), entry.getValue());
                    }
                }
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) return null;
                    currentUrl = new URL(new URL(currentUrl), loc).toString();
                    if (!currentUrl.startsWith("https://") && !currentUrl.startsWith("http://")) return null;
                    continue;
                }
                String ct = conn.getContentType();
                String fn = extractDispositionFilename(conn.getHeaderField("Content-Disposition"));
                long len = parseHeaderContentLength(conn);
                return new HeadInfo(code, ct, fn, len);
            }
            return null;
        } catch (IOException ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static StreamInfo inspect(String url, Map<String, String> headers) {
        return inspect(url, headers, false);
    }

    /** Inspects an HLS/DASH manifest or verifies a direct MP4/MKV stream URL via byte probe without downloading the video. */
    static StreamInfo inspect(String url, Map<String, String> headers, boolean forceHls) {
        return inspect(url, headers, forceHls, 5000);
    }

    static StreamInfo inspect(String url, Map<String, String> headers, boolean forceHls, int timeoutMs) {
        return inspect(url, headers, forceHls, timeoutMs, null);
    }

    /**
     * Same as {@link #inspect(String, Map, boolean, int)}, and when {@code expect} is a movie, also rejects
     * (returns null for) an MKV/MP4 whose embedded title or running time shows it is a different film.
     */
    static StreamInfo inspect(String url, Map<String, String> headers, boolean forceHls, int timeoutMs, MediaIdentity expect) {
        if (url == null || url.length() < 12 || (!forceHls && isNoiseUrl(url))) return null;
        Map<String, String> safeHeaders = headers != null ? new LinkedHashMap<>(headers) : Collections.emptyMap();
        boolean checkHls = forceHls || isHls(url);
        boolean checkDash = !checkHls && isDash(url);
        HttpURLConnection conn = null;
        try {
            String currentUrl = url;
            for (int hop = 0; hop < 5; hop++) {
                conn = (HttpURLConnection) new URL(currentUrl).openConnection();
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setInstanceFollowRedirects(false);
                for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
                    if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                        conn.setRequestProperty(entry.getKey(), entry.getValue());
                    }
                }
                if (!checkHls && !checkDash) {
                    conn.setRequestProperty("Range", "bytes=0-65535");
                }
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) return null;
                    currentUrl = new URL(new URL(currentUrl), loc).toString();
                    if (!currentUrl.startsWith("https://") && !currentUrl.startsWith("http://")) return null;
                    continue;
                }
                if (code != 200 && code != 206) return null;
                String ct = conn.getContentType();
                String ctl = ct != null ? ct.toLowerCase(Locale.ROOT) : "";
                if (checkHls || ctl.contains("mpegurl")) {
                    try (InputStream in = conn.getInputStream()) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        byte[] buf = new byte[4096];
                        int n;
                        while (out.size() < 65536 && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                        return parsePlaylist(currentUrl, safeHeaders, new String(out.toByteArray(), StandardCharsets.UTF_8), forceHls);
                    }
                }
                if (checkDash || ctl.contains("dash+xml")) {
                    try (InputStream in = conn.getInputStream()) {
                        byte[] buf = new byte[4096];
                        int n = in.read(buf);
                        if (n <= 0) return null;
                        String head = new String(buf, 0, n, StandardCharsets.UTF_8);
                        if (!head.contains("<MPD")) return null;
                        int h = inferHeightFromUrl(currentUrl);
                        List<String> audio = new ArrayList<>();
                        String langHint = inferLanguageFromUrl(currentUrl);
                        if (langHint != null) audio.add(langHint);
                        return new StreamInfo(currentUrl, safeHeaders, 0, h, 0, true, audio,
                            Collections.emptyList(), "", "", false, true, "", "", 0L);
                    }
                }
                try (InputStream in = conn.getInputStream()) {
                    byte[] head = new byte[65536];
                    int total = 0;
                    int n;
                    while (total < 128 && (n = in.read(head, total, head.length - total)) > 0) {
                        total += n;
                    }
                    if (!isPlayableDirectMedia(head, total, ct)) return null;
                    String textHead = new String(head, 0, Math.min(total, 64), StandardCharsets.ISO_8859_1).trim();
                    if (textHead.startsWith("#EXTM3U")) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        out.write(head, 0, total);
                        byte[] buf = new byte[4096];
                        while (out.size() < 65536 && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                        return parsePlaylist(currentUrl, safeHeaders, new String(out.toByteArray(), StandardCharsets.UTF_8), forceHls);
                    }
                    boolean isSeekable = (code == 206) && !isKnownUnseekableUrl(currentUrl);
                    String dispName = extractDispositionFilename(conn.getHeaderField("Content-Disposition"));
                    long contentLen = parseHeaderContentLength(conn);
                    if (isSeekable) {
                        isSeekable = canReadOffset(currentUrl, safeHeaders, contentLen, Math.min(timeoutMs, 4000));
                    }
                    boolean isMkv = total >= 4 && head[0] == 0x1A && head[1] == 0x45
                        && head[2] == (byte) 0xDF && head[3] == (byte) 0xA3;
                    boolean isMp4 = total >= 8 && ((head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p')
                        || (head[4] == 'm' && head[5] == 'o' && head[6] == 'o' && head[7] == 'v'));
                    if (isMkv || isMp4) {
                        // Read up to 64KB (already fetched by Range: bytes=0-65535) to verify real container dims & audio
                        while (total < head.length && (n = in.read(head, total, head.length - total)) > 0) {
                            total += n;
                        }
                        if (expect != null) {
                            ContainerInfo ci = isMkv ? parseMatroskaInfo(head, total) : parseMp4Info(head, total);
                            String why = expect.wrongFilmReason(ci.title, ci.durationSec);
                            if (why != null) {
                                System.out.println("Freedooom skipped wrong film for " + expect.title + ": " + why
                                    + " (" + new URL(currentUrl).getHost() + ")");
                                return null;
                            }
                        }
                        MkvMeta meta = isMkv ? parseMatroskaTracks(head, total) : parseMp4Meta(head, total);
                        if (meta != null && (meta.width > 0 || meta.height > 0 || !meta.audioLanguages.isEmpty())) {
                            int h = meta.height > 0 ? meta.height : inferHeightFromUrl(currentUrl);
                            return new StreamInfo(currentUrl, safeHeaders, meta.width, h, 0, false,
                                meta.audioLanguages, meta.subtitleLanguages, "", "", false, false, "", dispName, contentLen,
                                meta.width > 0 && meta.height > 0, isSeekable);
                        }
                    }
                    boolean isMpd = textHead.contains("<MPD");
                    int h = inferHeightFromUrl(currentUrl);
                    List<String> audio = new ArrayList<>();
                    String langHint = inferLanguageFromUrl(currentUrl);
                    if (langHint != null) audio.add(langHint);
                    return new StreamInfo(currentUrl, safeHeaders, 0, h, 0, isMpd, audio,
                        Collections.emptyList(), "", "", false, isMpd, "", dispName, contentLen, false, isMpd || isSeekable);
                }
            }
            return null;
        } catch (IOException ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static final class MkvMeta {
        final int width;
        final int height;
        final List<String> audioLanguages;
        final List<String> subtitleLanguages;

        MkvMeta(int width, int height, List<String> audioLanguages, List<String> subtitleLanguages) {
            this.width = width;
            this.height = height;
            this.audioLanguages = audioLanguages;
            this.subtitleLanguages = subtitleLanguages;
        }
    }

    /** Running time and embedded title read from a container header (0 / "" when absent). */
    static final class ContainerInfo {
        static final ContainerInfo NONE = new ContainerInfo(0L, "");
        final long durationSec;
        final String title;

        ContainerInfo(long durationSec, String title) {
            this.durationSec = Math.max(0L, durationSec);
            this.title = title != null ? title : "";
        }
    }

    /** Parses Matroska Segment Info (0x1549A966) for Duration (scaled by TimestampScale) and Title. */
    static ContainerInfo parseMatroskaInfo(byte[] buf, int len) {
        if (buf == null || len < 16) return ContainerInfo.NONE;
        int search = 0;
        while (search + 4 < len) {
            int idx = findBytes4(buf, len, search, (byte) 0x15, (byte) 0x49, (byte) 0xA9, (byte) 0x66);
            if (idx < 0) return ContainerInfo.NONE;
            search = idx + 4;
            // SeekHead entries reference the Info ID as SeekID data (0x53AB, size 0x84); skip those.
            if (idx >= 3 && (buf[idx - 3] & 0xFF) == 0x53 && (buf[idx - 2] & 0xFF) == 0xAB && (buf[idx - 1] & 0xFF) == 0x84) continue;
            long[] sz = readEbmlVint(buf, len, idx + 4, false);
            if (sz == null || sz[0] < 3 || sz[0] > 1_000_000L) continue;
            int pos = (int) sz[1];
            int end = (int) Math.min(len, pos + sz[0]);
            long scale = 1_000_000L;
            double duration = -1;
            String title = "";
            boolean sane = true;
            while (pos < end) {
                long[] eid = readEbmlVint(buf, end, pos, true);
                if (eid == null) { sane = false; break; }
                long[] esz = readEbmlVint(buf, end, (int) eid[1], false);
                if (esz == null) { sane = false; break; }
                int bs = (int) esz[1];
                long bodyLen = esz[0];
                if (bodyLen < 0 || bs + bodyLen > end) { sane = false; break; }
                int be = (int) (bs + bodyLen);
                if (eid[0] == 0x2AD7B1L && be > bs) {
                    long v = readBigEndianUint(buf, bs, be);
                    if (v > 0) scale = v;
                } else if (eid[0] == 0x4489L) {
                    if (bodyLen == 4) duration = Float.intBitsToFloat((int) readBigEndianUint(buf, bs, be));
                    else if (bodyLen == 8) duration = Double.longBitsToDouble(readBigEndianUint(buf, bs, be));
                } else if (eid[0] == 0x7BA9L && bodyLen > 0 && bodyLen <= 512) {
                    title = new String(buf, bs, (int) bodyLen, StandardCharsets.UTF_8).replace("\0", "").trim();
                }
                pos = be;
            }
            if (!sane && duration < 0 && title.isEmpty()) continue;
            long seconds = 0L;
            if (duration > 0 && !Double.isNaN(duration) && !Double.isInfinite(duration)) {
                double secs = duration * scale / 1_000_000_000.0;
                if (secs > 0 && secs < 48 * 3600) seconds = Math.round(secs);
            }
            return new ContainerInfo(seconds, title);
        }
        return ContainerInfo.NONE;
    }

    /** Parses an MP4 moov/mvhd header for the movie running time (title tags are not read). */
    static ContainerInfo parseMp4Info(byte[] buf, int len) {
        if (buf == null || len < 32) return ContainerInfo.NONE;
        int pos = 0;
        while (pos + 8 <= len) {
            long sz = readBigEndianUint(buf, pos, pos + 4);
            int headerLen = 8;
            if (sz == 1 && pos + 16 <= len) {
                sz = readBigEndianUint(buf, pos + 8, pos + 16);
                headerLen = 16;
            } else if (sz == 0) {
                sz = len - pos;
            }
            if (sz < headerLen) break;
            int boxEnd = (int) Math.min((long) len, pos + sz);
            if (isFourCc(buf, pos + 4, 'm', 'o', 'o', 'v')) {
                int p = pos + headerLen;
                while (p + 8 <= boxEnd) {
                    long csz = readBigEndianUint(buf, p, p + 4);
                    if (csz < 8) break;
                    int cend = (int) Math.min((long) boxEnd, p + csz);
                    if (isFourCc(buf, p + 4, 'm', 'v', 'h', 'd') && p + 12 <= cend) {
                        int ver = buf[p + 8] & 0xFF;
                        int tsOff = p + 12 + (ver == 1 ? 16 : 8);
                        int durLen = ver == 1 ? 8 : 4;
                        if (tsOff + 4 + durLen <= cend) {
                            long timescale = readBigEndianUint(buf, tsOff, tsOff + 4);
                            long dur = readBigEndianUint(buf, tsOff + 4, tsOff + 4 + durLen);
                            if (timescale > 0 && dur > 0 && dur != 0xFFFFFFFFL) {
                                long secs = dur / timescale;
                                if (secs > 0 && secs < 48 * 3600) return new ContainerInfo(secs, "");
                            }
                        }
                        return ContainerInfo.NONE;
                    }
                    p = cend;
                }
                return ContainerInfo.NONE;
            }
            pos = boxEnd;
        }
        return ContainerInfo.NONE;
    }

    /** Parses Matroska EBML Tracks (0x1654AE6B) for real Video PixelWidth/PixelHeight and Audio (TrackType=2) languages. */
    static MkvMeta parseMatroskaTracks(byte[] buf, int len) {
        if (buf == null || len < 16) return null;
        int search = 0;
        while (search + 4 < len) {
            int idx = findBytes4(buf, len, search, (byte) 0x16, (byte) 0x54, (byte) 0xAE, (byte) 0x6B);
            if (idx < 0) return null;
            search = idx + 4;
            long[] sz = readEbmlVint(buf, len, idx + 4, false);
            if (sz == null || sz[0] < 8) continue;
            int pos = (int) sz[1];
            if (pos >= len || (buf[pos] & 0xFF) != 0xAE) continue; // skip SeekHead references to Tracks ID
            int end = (int) Math.min(len, pos + sz[0]);
            int vw = 0, vh = 0;
            List<String> audios = new ArrayList<>();
            List<String> subs = new ArrayList<>();
            while (pos < end) {
                long[] eid = readEbmlVint(buf, end, pos, true);
                if (eid == null) break;
                long[] esz = readEbmlVint(buf, end, (int) eid[1], false);
                if (esz == null) break;
                int bodyStart = (int) esz[1];
                int bodyEnd = (int) Math.min(end, bodyStart + esz[0]);
                if (eid[0] == 0xAEL) { // TrackEntry
                    int trackType = 0;
                    String langRaw = "";
                    int tpos = bodyStart;
                    while (tpos < bodyEnd) {
                        long[] tid = readEbmlVint(buf, bodyEnd, tpos, true);
                        if (tid == null) break;
                        long[] tsz = readEbmlVint(buf, bodyEnd, (int) tid[1], false);
                        if (tsz == null) break;
                        int ts = (int) tsz[1];
                        int te = (int) Math.min(bodyEnd, ts + tsz[0]);
                        if (tid[0] == 0x83L && te > ts) { // TrackType (1=Video, 2=Audio, 17=Subtitle)
                            trackType = (int) readBigEndianUint(buf, ts, te);
                        } else if ((tid[0] == 0x22B59CL || tid[0] == 0x22B59DL) && (te - ts) <= 16) {
                            String v = new String(buf, ts, te - ts, StandardCharsets.US_ASCII).replace("\0", "").trim();
                            if (!v.isEmpty() && (langRaw.isEmpty() || tid[0] == 0x22B59DL)) langRaw = v;
                        } else if (tid[0] == 0xE0L) { // Video
                            int vpos = ts;
                            while (vpos < te) {
                                long[] vid = readEbmlVint(buf, te, vpos, true);
                                if (vid == null) break;
                                long[] vsz = readEbmlVint(buf, te, (int) vid[1], false);
                                if (vsz == null) break;
                                int vs = (int) vsz[1];
                                int ve = (int) Math.min(te, vs + vsz[0]);
                                if (vid[0] == 0xB0L) vw = (int) readBigEndianUint(buf, vs, ve);
                                else if (vid[0] == 0xBAL) vh = (int) readBigEndianUint(buf, vs, ve);
                                vpos = ve;
                            }
                        }
                        tpos = te;
                    }
                    if (!langRaw.isEmpty() && !"und".equalsIgnoreCase(langRaw)) {
                        String canon = canonicalLanguage(langRaw);
                        String label = canon != null ? canon : langRaw;
                        if (trackType == 2 && !audios.contains(label)) audios.add(label);
                        else if (trackType == 17 && !subs.contains(label)) subs.add(label);
                    }
                }
                pos = bodyEnd;
            }
            if (vw > 0 || vh > 0 || !audios.isEmpty() || !subs.isEmpty()) {
                return new MkvMeta(vw, vh, audios, subs);
            }
        }
        return null;
    }

    private static int findBytes4(byte[] buf, int len, int start, byte b0, byte b1, byte b2, byte b3) {
        int limit = len - 4;
        for (int i = start; i <= limit; i++) {
            if (buf[i] == b0 && buf[i + 1] == b1 && buf[i + 2] == b2 && buf[i + 3] == b3) return i;
        }
        return -1;
    }

    private static long[] readEbmlVint(byte[] buf, int end, int pos, boolean keepMarker) {
        if (pos >= end) return null;
        int first = buf[pos] & 0xFF;
        if (first == 0) return null;
        int mask = 0x80;
        int width = 1;
        while (width <= 8 && (first & mask) == 0) {
            mask >>= 1;
            width++;
        }
        if (width > 8 || pos + width > end) return null;
        long val = keepMarker ? first : (first & (mask - 1));
        for (int i = 1; i < width; i++) {
            val = (val << 8) | (buf[pos + i] & 0xFF);
        }
        return new long[] { val, pos + width };
    }

    private static long readBigEndianUint(byte[] buf, int start, int end) {
        long v = 0;
        for (int i = start; i < end && i < start + 8; i++) {
            v = (v << 8) | (buf[i] & 0xFF);
        }
        return v;
    }

    /** Parses ISO BMFF / MP4 moov->trak boxes for true video tkhd dimensions and audio/sub mdhd ISO-639-2 languages. */
    static MkvMeta parseMp4Meta(byte[] buf, int len) {
        if (buf == null || len < 32) return null;
        int vw = 0, vh = 0;
        List<String> audios = new ArrayList<>();
        List<String> subs = new ArrayList<>();
        int pos = 0;
        while (pos + 8 <= len) {
            long sz = readBigEndianUint(buf, pos, pos + 4);
            int headerLen = 8;
            if (sz == 1 && pos + 16 <= len) {
                sz = readBigEndianUint(buf, pos + 8, pos + 16);
                headerLen = 16;
            } else if (sz == 0) {
                sz = len - pos;
            }
            if (sz < headerLen) break;
            int boxEnd = (int) Math.min((long) len, pos + sz);
            if (isFourCc(buf, pos + 4, 'm', 'o', 'o', 'v')) {
                int p = pos + headerLen;
                while (p + 8 <= boxEnd) {
                    long tsz = readBigEndianUint(buf, p, p + 4);
                    if (tsz < 8) break;
                    int tend = (int) Math.min((long) boxEnd, p + tsz);
                    if (isFourCc(buf, p + 4, 't', 'r', 'a', 'k')) {
                        int tw = 0, th = 0;
                        String handler = "";
                        String lang = "";
                        int tp = p + 8;
                        while (tp + 8 <= tend) {
                            long csz = readBigEndianUint(buf, tp, tp + 4);
                            if (csz < 8) break;
                            int cend = (int) Math.min((long) tend, tp + csz);
                            if (isFourCc(buf, tp + 4, 't', 'k', 'h', 'd') && tp + 12 < cend) {
                                int ver = buf[tp + 8] & 0xFF;
                                int whOff = tp + (ver == 1 ? 96 : 84);
                                if (whOff + 8 <= cend) {
                                    tw = (int) (readBigEndianUint(buf, whOff, whOff + 4) >>> 16);
                                    th = (int) (readBigEndianUint(buf, whOff + 4, whOff + 8) >>> 16);
                                }
                            } else if (isFourCc(buf, tp + 4, 'm', 'd', 'i', 'a')) {
                                int mp = tp + 8;
                                while (mp + 8 <= cend) {
                                    long msz = readBigEndianUint(buf, mp, mp + 4);
                                    if (msz < 8) break;
                                    int mend = (int) Math.min((long) cend, mp + msz);
                                    if (isFourCc(buf, mp + 4, 'm', 'd', 'h', 'd') && mp + 12 < mend) {
                                        int ver = buf[mp + 8] & 0xFF;
                                        int langOff = mp + (ver == 1 ? 40 : 28);
                                        if (langOff + 2 <= mend) {
                                            int packed = (int) readBigEndianUint(buf, langOff, langOff + 2);
                                            char c1 = (char) (((packed >> 10) & 0x1F) + 0x60);
                                            char c2 = (char) (((packed >> 5) & 0x1F) + 0x60);
                                            char c3 = (char) ((packed & 0x1F) + 0x60);
                                            if (c1 >= 'a' && c1 <= 'z' && c2 >= 'a' && c2 <= 'z' && c3 >= 'a' && c3 <= 'z') {
                                                lang = "" + c1 + c2 + c3;
                                            }
                                        }
                                    } else if (isFourCc(buf, mp + 4, 'h', 'd', 'l', 'r') && mp + 20 <= mend) {
                                        handler = new String(buf, mp + 16, 4, StandardCharsets.US_ASCII);
                                    }
                                    mp = mend;
                                }
                            }
                            tp = cend;
                        }
                        if ("vide".equals(handler) && tw > 0 && th > 0 && tw <= 8192 && th <= 4320) {
                            if (effectiveHeight(tw, th) > effectiveHeight(vw, vh)
                                    || (effectiveHeight(tw, th) == effectiveHeight(vw, vh) && tw * (long) th > vw * (long) vh)) {
                                vw = tw;
                                vh = th;
                            }
                        } else if (!lang.isEmpty() && !"und".equals(lang)) {
                            String canon = canonicalLanguage(lang);
                            String label = canon != null ? canon : lang;
                            if ("soun".equals(handler) && !audios.contains(label)) audios.add(label);
                            else if (("sbtl".equals(handler) || "text".equals(handler)) && !subs.contains(label)) subs.add(label);
                        }
                    }
                    p = tend;
                }
                break;
            }
            pos = boxEnd;
        }
        if (vw > 0 || vh > 0 || !audios.isEmpty() || !subs.isEmpty()) {
            return new MkvMeta(vw, vh, audios, subs);
        }
        return null;
    }

    private static boolean isFourCc(byte[] b, int off, char c0, char c1, char c2, char c3) {
        return off + 4 <= b.length && b[off] == c0 && b[off + 1] == c1 && b[off + 2] == c2 && b[off + 3] == c3;
    }
}
