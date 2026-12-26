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
    private static final Pattern AD_HOST_NOISE = Pattern.compile(
        "(?i)(?:doubleclick|googlesyndication|googleadservices|adsystem|adservice|imasdk)");
    private static final Pattern ASSET_NOISE = Pattern.compile(
        "(?i)(?:(?:^|[/\\\\_-])(?:audio|sub|subs|subtitle|subtitles|caption|captions)(?:[_\\-.][^/]*)?\\.m3u8(?:[?#].*)?$|" +
        "\\.(?:ts|m4s|vtt|srt|jpg|jpeg|png|webp|gif|svg|woff2?|css|js)(?:[?#].*)?$)");
    private static final Pattern DIRECT_VIDEO_EXT = Pattern.compile(
        "(?i)\\.(?:mkv|mp4|m4v|webm)(?:[?#].*)?$");
    private static final Pattern DIRECT_VIDEO_DIR_NOISE = Pattern.compile(
        "(?i)/(?:ads?|preroll|intro-ad|vast|vmap|beacon|analytics|telemetry|thumbnails?|sprites?|storyboards?|trailers?|teasers?|previews?|posters?|banners?)/");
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
    private static final Map<String, String> LANG_EXACT_CANONICAL = new java.util.HashMap<>(128);
    private static final Map<String, String> LANG_EXACT_ISO = new java.util.HashMap<>(128);
    private static final String[] LANG_CANONICAL_NAMES;
    private static final String[] LANG_CANONICAL_LOWER;
    private static final String[][] LANG_ALIAS_LISTS;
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
        int n = LANG_CODES.size();
        LANG_CANONICAL_NAMES = new String[n];
        LANG_CANONICAL_LOWER = new String[n];
        LANG_ALIAS_LISTS = new String[n][];
        int idx = 0;
        for (Map.Entry<String, String[]> e : LANG_CODES.entrySet()) {
            String canon = e.getKey();
            String lo = canon.toLowerCase(Locale.ROOT);
            String[] aliases = e.getValue();
            LANG_CANONICAL_NAMES[idx] = canon;
            LANG_CANONICAL_LOWER[idx] = lo;
            LANG_ALIAS_LISTS[idx] = aliases;
            LANG_EXACT_CANONICAL.put(lo, canon);
            LANG_EXACT_CANONICAL.put(canon, canon);
            LANG_EXACT_ISO.put(lo, aliases[0]);
            LANG_EXACT_ISO.put(canon, aliases[0]);
            for (String a : aliases) {
                LANG_EXACT_CANONICAL.put(a, canon);
                LANG_EXACT_ISO.put(a, aliases[0]);
            }
            idx++;
        }
    }

    enum AudioEvidence {
        CONFIRMED,
        UNVERIFIED,
        MISMATCH
    }

    /** Answers whether this device can decode an audio MIME type. Unset means every codec plays (the desktop's mpv). */
    interface AudioDecoderSupport {
        boolean canDecode(String mime);
    }

    private static volatile AudioDecoderSupport audioDecoderSupport;

    static void setAudioDecoderSupport(AudioDecoderSupport support) {
        audioDecoderSupport = support;
    }

    private static volatile boolean allow720p;

    static void setAllow720p(boolean enabled) {
        allow720p = enabled;
    }

    static boolean allow720p() {
        return allow720p;
    }

    /** True unless the device is known to lack a decoder. A codec we could not identify never counts against a track. */
    static boolean canDecodeAudio(String mime) {
        if (mime == null || mime.isEmpty() || "audio/raw".equals(mime)) return true;
        AudioDecoderSupport support = audioDecoderSupport;
        return support == null || support.canDecode(mime);
    }

    /** Maps a Matroska CodecID to the MIME type ExoPlayer's MatroskaExtractor gives the track. */
    static String matroskaAudioMime(String codecId) {
        if (codecId == null) return null;
        String id = codecId.trim();
        if (id.startsWith("A_AAC")) return "audio/mp4a-latm";
        switch (id) {
            case "A_AC3": return "audio/ac3";
            case "A_EAC3": return "audio/eac3";
            case "A_DTS":
            case "A_DTS/EXPRESS": return "audio/vnd.dts";
            case "A_DTS/LOSSLESS": return "audio/vnd.dts.hd";
            case "A_TRUEHD": return "audio/true-hd";
            case "A_MPEG/L3": return "audio/mpeg";
            case "A_MPEG/L2": return "audio/mpeg-L2";
            case "A_OPUS": return "audio/opus";
            case "A_VORBIS": return "audio/vorbis";
            case "A_FLAC": return "audio/flac";
            case "A_PCM/INT/LIT":
            case "A_PCM/INT/BIG":
            case "A_PCM/FLOAT/IEEE": return "audio/raw";
            default: return null;
        }
    }

    /** Maps an MP4 audio sample-entry type (stsd) to its MIME type. */
    static String mp4AudioMime(String fourcc) {
        if (fourcc == null) return null;
        switch (fourcc) {
            case "mp4a": return "audio/mp4a-latm";
            case "ac-3": return "audio/ac3";
            case "ec-3": return "audio/eac3";
            case "ac-4": return "audio/ac4";
            case "dtsc": return "audio/vnd.dts";
            case "dtsh":
            case "dtsl": return "audio/vnd.dts.hd";
            case "dtse": return "audio/vnd.dts.hd;profile=lbr";
            case "dtsx": return "audio/vnd.dts.uhd;profile=p2";
            case "mlpa": return "audio/true-hd";
            case "Opus": return "audio/opus";
            case "fLaC": return "audio/flac";
            case ".mp3": return "audio/mpeg";
            case "alac": return "audio/alac";
            case "lpcm":
            case "sowt":
            case "twos": return "audio/raw";
            default: return null;
        }
    }

    /** Short codec name for notices and source labels ("DTS", "TrueHD"). */
    static String audioCodecName(String mime) {
        if (mime == null) return "";
        if (mime.startsWith("audio/vnd.dts")) return "DTS";
        switch (mime) {
            case "audio/true-hd": return "TrueHD";
            case "audio/ac4": return "AC-4";
            case "audio/eac3":
            case "audio/eac3-joc": return "E-AC-3";
            case "audio/ac3": return "AC-3";
            case "audio/mp4a-latm": return "AAC";
            case "audio/opus": return "Opus";
            case "audio/flac": return "FLAC";
            case "audio/mpeg": return "MP3";
            case "audio/mpeg-L2": return "MP2";
            case "audio/alac": return "ALAC";
            default: return mime.startsWith("audio/") ? mime.substring(6) : mime;
        }
    }

    /** Keeps the first codec seen per language, for languages present only on tracks this device cannot decode. */
    private static Map<String, String> undecodableOnly(Map<String, String> undecodable, List<String> playable) {
        if (undecodable == null || undecodable.isEmpty()) return Collections.emptyMap();
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : undecodable.entrySet()) {
            boolean playableToo = false;
            for (String p : playable) {
                if (sameLanguage(p, e.getKey())) { playableToo = true; break; }
            }
            if (!playableToo && !out.containsKey(e.getKey())) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    private static String canonicalOr(String language) {
        String canon = canonicalLanguage(language);
        return canon != null ? canon : language;
    }

    private static boolean sameLanguage(String a, String b) {
        if (a == null || b == null) return false;
        String ca = canonicalLanguage(a);
        String cb = canonicalLanguage(b);
        return ca != null && cb != null ? ca.equals(cb) : a.equalsIgnoreCase(b);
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

    // Best supported track seen in a container for each language. Bitrate is
    // often absent from file headers and is reported only by the player.
    static final class AudioTrack {
        final String codec;
        final int channels;
        final boolean secondary;

        AudioTrack(String mime, int channels, boolean secondary) {
            this.codec = audioCodecName(mime);
            this.channels = channels;
            this.secondary = secondary;
        }

        static AudioTrack better(AudioTrack a, AudioTrack b) {
            return audioPreference(a.channels, 0, a.secondary) >= audioPreference(b.channels, 0, b.secondary) ? a : b;
        }
    }

    enum SeekStatus { VERIFIED, UNKNOWN, REJECTED }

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
        final SeekStatus seekStatus;
        // A provider description can help choose what to probe, but cannot confirm a spoken track.
        final boolean audioHintOnly;
        /** Languages the container carries only on tracks this device cannot decode (language -> codec, e.g. English -> DTS). */
        final Map<String, String> undecodableAudio;
        final Map<String, AudioTrack> audioTracks;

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
            this(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                siteName, pageUrl, hls, dash, providerId, releaseLabel, fileSizeBytes, containerVerifiedDims, seekable,
                Collections.emptyMap());
        }

        StreamInfo(String url, Map<String, String> headers, int maxWidth, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls, boolean dash,
                   String providerId, String releaseLabel, long fileSizeBytes, boolean containerVerifiedDims,
                   boolean seekable, Map<String, String> undecodableAudio) {
            this(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                siteName, pageUrl, hls, dash, providerId, releaseLabel, fileSizeBytes, containerVerifiedDims,
                seekable ? SeekStatus.VERIFIED : SeekStatus.REJECTED, undecodableAudio, false);
        }

        private StreamInfo(String url, Map<String, String> headers, int maxWidth, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls, boolean dash,
                   String providerId, String releaseLabel, long fileSizeBytes, boolean containerVerifiedDims,
                   SeekStatus seekStatus, Map<String, String> undecodableAudio, boolean audioHintOnly) {
            this(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist, audioLanguages, subtitleLanguages,
                siteName, pageUrl, hls, dash, providerId, releaseLabel, fileSizeBytes, containerVerifiedDims,
                seekStatus, undecodableAudio, audioHintOnly, Collections.emptyMap());
        }

        private StreamInfo(String url, Map<String, String> headers, int maxWidth, int maxHeight, long maxBandwidth,
                   boolean masterPlaylist, List<String> audioLanguages, List<String> subtitleLanguages,
                   String siteName, String pageUrl, boolean hls, boolean dash,
                   String providerId, String releaseLabel, long fileSizeBytes, boolean containerVerifiedDims,
                   SeekStatus seekStatus, Map<String, String> undecodableAudio, boolean audioHintOnly,
                   Map<String, AudioTrack> audioTracks) {
            this.audioTracks = audioTracks;
            this.audioHintOnly = audioHintOnly;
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
            this.seekStatus = seekStatus;
            this.seekable = seekStatus == SeekStatus.VERIFIED;
            this.undecodableAudio = undecodableOnly(undecodableAudio, this.audioLanguages);
        }

        StreamInfo withSite(String site, String page) {
            return new StreamInfo(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist,
                audioLanguages, subtitleLanguages, site, page, hls, dash, providerId, releaseLabel, fileSizeBytes,
                containerVerifiedDims, seekStatus, undecodableAudio, audioHintOnly, audioTracks);
        }

        StreamInfo withProvider(String nextProviderId, String nextSiteName, String nextReleaseLabel, long nextSize) {
            return new StreamInfo(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist,
                audioLanguages, subtitleLanguages,
                nextSiteName != null && !nextSiteName.isEmpty() ? nextSiteName : siteName,
                pageUrl, hls, dash,
                nextProviderId != null && !nextProviderId.isEmpty() ? nextProviderId : providerId,
                nextReleaseLabel != null && !nextReleaseLabel.isEmpty() ? nextReleaseLabel : releaseLabel,
                nextSize > 0 ? nextSize : fileSizeBytes, containerVerifiedDims, seekStatus, undecodableAudio, audioHintOnly, audioTracks);
        }

        StreamInfo withHints(String langHint, int heightHint) {
            int newH = containerVerifiedDims ? maxHeight : Math.max(maxHeight, heightHint);
            List<String> langs = new ArrayList<>(audioLanguages);
            if ((audioHintOnly || (!hasConfirmedCanonicalAudio() && undecodableAudio.isEmpty()))
                    && langHint != null && !langHint.isEmpty()) {
                for (String canonical : extractLanguagesFromText(langHint)) {
                    // A page label cannot make a track this device cannot decode playable.
                    if (!hasAudioLanguage(canonical) && !hasUndecodableAudio(canonical)) {
                        langs.add(canonical);
                    }
                }
            }
            if (newH == maxHeight && langs.size() == audioLanguages.size()) return this;
            return new StreamInfo(url, headers, maxWidth, newH, maxBandwidth, masterPlaylist,
                langs, subtitleLanguages, siteName, pageUrl, hls, dash, providerId, releaseLabel, fileSizeBytes,
                containerVerifiedDims, seekStatus, undecodableAudio, audioHintOnly || langs.size() > audioLanguages.size(), audioTracks);
        }

        StreamInfo withPlayback(int width, int height, boolean canSeek) {
            if (width <= 0 || height <= 0) return withSeekable(canSeek);
            return new StreamInfo(url, headers, width, height, maxBandwidth, masterPlaylist,
                audioLanguages, subtitleLanguages, siteName, pageUrl, hls, dash, providerId, releaseLabel,
                fileSizeBytes, true, canSeek ? SeekStatus.VERIFIED : SeekStatus.REJECTED,
                undecodableAudio, audioHintOnly, audioTracks);
        }

        StreamInfo withSeekable(boolean value) {
            return withSeekStatus(value ? SeekStatus.VERIFIED : SeekStatus.REJECTED);
        }

        StreamInfo withSeekStatus(SeekStatus value) {
            if (value == seekStatus) return this;
            return new StreamInfo(url, headers, maxWidth, maxHeight, maxBandwidth, masterPlaylist,
                audioLanguages, subtitleLanguages, siteName, pageUrl, hls, dash, providerId, releaseLabel,
                fileSizeBytes, containerVerifiedDims, value, undecodableAudio, audioHintOnly, audioTracks);
        }

        /** Merges richer evidence (late audio tags, subtitles, resolution, provider metadata) for the same URL. */
        StreamInfo merge(StreamInfo other) {
            if (other == null) return this;
            // Same URL, same file: a track the container showed to be undecodable stays undecodable,
            // whatever language a page label or late hint attached to the URL.
            Map<String, String> mergedUndecodable = new LinkedHashMap<>(undecodableAudio);
            for (Map.Entry<String, String> e : other.undecodableAudio.entrySet()) {
                mergedUndecodable.putIfAbsent(e.getKey(), e.getValue());
            }
            boolean measuredAudio = hasConfirmedCanonicalAudio() || other.hasConfirmedCanonicalAudio()
                || !mergedUndecodable.isEmpty();
            Set<String> mergedAudio = new LinkedHashSet<>();
            for (String a : audioLanguages) {
                if (audioHintOnly && measuredAudio) continue;
                if (!other.hasUndecodableAudio(a)) mergedAudio.add(a);
            }
            for (String a : other.audioLanguages) {
                if (other.audioHintOnly && measuredAudio) continue;
                if (a == null || a.trim().isEmpty()) continue;
                if (hasUndecodableAudio(a)) continue;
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
            Map<String, AudioTrack> tracks = new LinkedHashMap<>(audioTracks);
            other.audioTracks.forEach((lang, track) -> tracks.merge(lang, track, AudioTrack::better));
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
                // An inconclusive request must not erase a successful probe of the same URL.
                seekStatus == SeekStatus.UNKNOWN ? other.seekStatus
                    : other.seekStatus == SeekStatus.REJECTED ? SeekStatus.REJECTED : seekStatus,
                mergedUndecodable, !measuredAudio && (audioHintOnly || other.audioHintOnly), tracks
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
            if (audioHintOnly) return false;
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

        /** True when the file has this language only on tracks the device cannot decode (e.g. English DTS on a TV without DTS). */
        boolean hasUndecodableAudio(String language) {
            if (language == null || language.isEmpty() || "Original".equalsIgnoreCase(language)) return false;
            if (undecodableAudio.isEmpty() || hasAudioLanguage(language)) return false;
            for (String lang : undecodableAudio.keySet()) {
                if (matchesLanguage(lang, language)) return true;
            }
            return false;
        }

        /** Codec of the undecodable track in this language ("DTS"), or "" if there is none. */
        String undecodableCodec(String language) {
            if (!hasUndecodableAudio(language)) return "";
            for (Map.Entry<String, String> e : undecodableAudio.entrySet()) {
                if (matchesLanguage(e.getKey(), language)) return e.getValue();
            }
            return "";
        }

        boolean isWrongDub(String originalLanguage) {
            if (audioHintOnly) return false;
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
            if (audioHintOnly) return AudioEvidence.UNVERIFIED;
            boolean wantsSpecific = preferredLanguage != null && !preferredLanguage.isEmpty()
                && !"Original".equalsIgnoreCase(preferredLanguage);
            if (wantsSpecific) {
                if (hasAudioLanguage(preferredLanguage)) return AudioEvidence.CONFIRMED;
                // The language is in the file but this device cannot play it: as good as absent.
                if (hasUndecodableAudio(preferredLanguage)) return AudioEvidence.MISMATCH;
                return hasConfirmedCanonicalAudio() ? AudioEvidence.MISMATCH : AudioEvidence.UNVERIFIED;
            }
            String orig = canonicalLanguage(originalLanguage);
            if (orig != null) {
                if (hasAudioLanguage(orig)) return AudioEvidence.CONFIRMED;
                return isWrongDub(orig) || hasUndecodableAudio(orig) ? AudioEvidence.MISMATCH : AudioEvidence.UNVERIFIED;
            }
            return hasConfirmedCanonicalAudio() ? AudioEvidence.CONFIRMED : AudioEvidence.UNVERIFIED;
        }

        int score(String preferredLanguage) {
            return score(preferredLanguage, null);
        }

        int score(String preferredLanguage, String originalLanguage) {
            String wanted = preferredLanguage == null || preferredLanguage.isEmpty()
                    || "Original".equalsIgnoreCase(preferredLanguage) ? originalLanguage : preferredLanguage;
            int audio;
            if (audioLanguages.isEmpty() && !undecodableAudio.isEmpty()) audio = 0;
            else if (wanted == null || wanted.isEmpty()) audio = 4;
            else if (hasAudioLanguage(wanted)) audio = audioHintOnly ? 3 : 4;
            else if (hasUndecodableAudio(wanted) || hasConfirmedCanonicalAudio()) audio = 1;
            else audio = audioHintOnly ? 1 : 2;

            // Independent ordered fields. No bandwidth, release size or provider bonus can
            // cross a language, seeking or resolution boundary.
            int height = Math.max(0, Math.min(2160, effectiveHeight()));
            int quality = height >= 2000 ? 5 : height >= 1400 ? 4 : height >= 1000 ? 3
                : height >= 700 ? 2 : height > 0 ? 1 : 0;
            AudioTrack track = audioTracks.get(canonicalLanguage(wanted));
            int audioTie = track == null ? 0 : track.secondary ? -500 : Math.min(8, track.channels) * 100;
            int tie = audioTie + (containerVerifiedDims ? 4000 : 0) + (seekable && !hls && !dash ? 1000 : 0)
                + (seekable && !hls && !dash && ParallelRangeFetcher.isR2(url) ? 3000 : 0)
                + (masterPlaylist ? 400 : 0)
                + (fileSizeBytes > 28_000_000_000L ? 0 : 250)
                + (int)Math.min(200L, Math.max(0L, maxBandwidth / 100000L));
            return audio * 1_000_000 + (seekable ? 120_000 : seekStatus == SeekStatus.UNKNOWN ? 60_000 : 0) + quality * 10_000 + tie;
        }

        boolean canPrepare(String preferred, String original) {
            return seekable && meetsVideoMinimum(maxWidth,maxHeight)
                && audioEvidence(preferred,original) != AudioEvidence.MISMATCH;
        }

        boolean idealFor(String preferred, String original) {
            return canPrepare(preferred,original) && !hls && !dash && isVerified4K()
                && audioEvidence(preferred, original) == AudioEvidence.CONFIRMED;
        }

        boolean improvesPlayback(StreamInfo current, String preferred, String original) {
            return current != null && !url.equals(current.url) && seekable && !hls && !dash && containerVerifiedDims
                && meetsVideoMinimum(maxWidth,maxHeight) && audioEvidence(preferred, original) == AudioEvidence.CONFIRMED
                && (!current.seekable || (isVerified4K() && !current.isVerified4K())
                    || (meetsFullHdMinimum(maxWidth, maxHeight) && !meetsFullHdMinimum(current.maxWidth, current.maxHeight)));
        }

        String qualityLabel() {
            return StreamSniffer.qualityLabel(maxWidth, maxHeight);
        }

        private String seekLabel() {
            if (seekStatus == SeekStatus.UNKNOWN) return "Seek unverified";
            if (!seekable) return "No seek";
            return hls || dash ? "Seek untested" : "Seekable";
        }

        String sourceLabel(String preferred, String original) {
            String wanted = "Original".equalsIgnoreCase(preferred) ? original : preferred;
            String video = effectiveHeight() <= 0 ? "Unknown" : qualityLabel() + (containerVerifiedDims ? "" : " (listed)");
            Set<String> languages = new LinkedHashSet<>();
            if (hasAudioLanguage(wanted)) languages.add(canonicalOr(wanted));
            for (String track : audioLanguages) {
                String lang = canonicalLanguage(track);
                if (lang != null) languages.add(lang);
            }
            String audio = languages.isEmpty() ? "Unknown" : String.join(", ", languages);
            if (audioHintOnly) audio += " (unverified)";
            AudioTrack selected = audioTracks.get(canonicalLanguage(wanted));
            if (selected != null && (!selected.codec.isEmpty() || selected.channels > 0)) {
                audio += " · " + wanted;
                if (!selected.codec.isEmpty()) audio += " " + selected.codec;
                if (selected.channels > 0) audio += " " + selected.channels + "ch";
            }
            for (Map.Entry<String, String> track : undecodableAudio.entrySet()) {
                audio += " · " + track.getKey() + " " + track.getValue() + " unsupported";
            }
            return video + "  ·  " + seekLabel() + "\nAudio  " + audio;
        }

        String displayBadge(String preferredLanguage) {
            StringBuilder sb = new StringBuilder();
            sb.append(qualityLabel());
            if (hasAudioLanguage(preferredLanguage)) {
                sb.append(" · ").append(preferredLanguage);
            } else if (!audioLanguages.isEmpty() && audioLanguages.size() == 1) {
                String only = audioLanguages.get(0);
                if (only != null && !only.isEmpty() && !"und".equalsIgnoreCase(only)) {
                    sb.append(" · ").append(only);
                }
            } else if (audioLanguages.size() > 1) {
                // Name the default track so a list of dubs reads "Hindi +2", not a bare count.
                String first = audioLanguages.get(0);
                if (first != null && !first.isEmpty() && !"und".equalsIgnoreCase(first)) {
                    sb.append(" · ").append(first).append(" +").append(audioLanguages.size() - 1);
                } else {
                    sb.append(" · ").append(audioLanguages.size()).append(" audio");
                }
            }
            if (audioHintOnly) sb.append(" (unverified)");
            String missingCodec = undecodableCodec(preferredLanguage);
            if (!missingCodec.isEmpty()) {
                sb.append(" · ").append(canonicalOr(preferredLanguage)).append(" is ").append(missingCodec)
                    .append(" (unsupported)");
            }
            sb.append(" · ").append(seekLabel());
            return sb.toString();
        }
    }

    static boolean isKnownUnseekableUrl(String url) {
        if (url == null) return false;
        return url.toLowerCase(Locale.ROOT).contains("video-downloads.googleusercontent.com");
    }

    // Accept cinema crops (e.g. 1920×800), but never promote 1280×960 to Full HD.
    static boolean meetsFullHdMinimum(int width, int height) {
        // Some releases crop a few edge columns as well as the black bars.
        return height >= 1080 || (width >= 1900 && height > 720);
    }

    static boolean meetsVideoMinimum(int width, int height) {
        return meetsVideoMinimum(width, height, allow720p);
    }

    static boolean meetsVideoMinimum(int width, int height, boolean allow720) {
        return meetsFullHdMinimum(width, height)
            || (allow720 && (height >= 720 || (width >= 1200 && height >= 480)));
    }

    static String wantedLanguage(String preferred, String original) {
        String value = preferred == null || preferred.isEmpty() || "Original".equalsIgnoreCase(preferred)
            ? original : preferred;
        return value == null || value.isEmpty() ? "" : canonicalOr(value);
    }

    // A structured language tag takes precedence over a translated or misleading
    // display name. Only use a label when it identifies one language unambiguously.
    static String trackLanguage(String tag, String label) {
        String code = tag == null ? "" : tag.trim().toLowerCase(Locale.ROOT);
        if (!code.isEmpty() && !code.equals("und") && !code.equals("default") && !code.equals("original")) {
            String primary = code.split("[-_]", 2)[0];
            if (primary.matches("[a-z]{2,3}")) return canonicalLanguage(primary);
            label = code;
        }
        if (label == null) return null;
        String name = label.toLowerCase(Locale.ROOT).trim();
        String found = null;
        for (Map.Entry<String,String[]> entry : LANG_CODES.entrySet()) {
            for (String alias : entry.getValue()) {
                if (!name.equals(alias) && (alias.length() < 3 || !hasWord(name, alias))) continue;
                if (found != null && !found.equals(entry.getKey())) return null;
                found = entry.getKey();
                break;
            }
        }
        return found;
    }

    static long audioPreference(int channels, int bitrate, boolean commentary) {
        return (commentary ? 0L : 100_000_000_000L)
            + Math.min(32, Math.max(0, channels)) * 2_200_000_000L + Math.max(0, bitrate);
    }

    // The queue is for silent preparation. Playback must also pass the actual
    // selected-track and timeline checks in NativePlayer.
    static List<StreamInfo> playbackQueue(List<StreamInfo> candidates, String preferred, String original) {
        List<StreamInfo> queue = new ArrayList<>(rankStreams(candidates,preferred,original).streams);
        queue.removeIf(s -> !s.canPrepare(preferred,original));
        queue.sort(java.util.Comparator.comparingInt((StreamInfo s) ->
            (meetsFullHdMinimum(s.maxWidth, s.maxHeight) ? 16 : 0)
            + (s.audioEvidence(preferred,original) == AudioEvidence.CONFIRMED ? 8 : 0)
            + (overHostSpeedCap(s) ? 0 : 4)
            + (s.containerVerifiedDims ? 2 : 0) + (!s.hls && !s.dash ? 1 : 0)).reversed());
        return queue;
    }

    // PixelDrain gives anonymous users 6 GB a day per IP, then serves the whole network at
    // speed_limit (1 MiB/s on 2026-12-20). A 4K file cannot buffer at that rate.
    static final String PIXELDRAIN_LIMITS_URL = "https://pixeldrain.com/api/misc/rate_limits";
    private static volatile long pixeldrainCapBytesPerSec;
    private static final java.util.concurrent.atomic.AtomicLong pixeldrainCheckedAtMs =
        new java.util.concurrent.atomic.AtomicLong();

    static void setPixeldrainSpeedCap(long bytesPerSec) {
        pixeldrainCapBytesPerSec = Math.max(0L, bytesPerSec);
        pixeldrainCheckedAtMs.set(System.currentTimeMillis());
    }

    /** speed_limit in bytes/s once transfer_limit_used reaches transfer_limit, else 0. */
    static long parsePixeldrainCap(String json) {
        Map<String, Object> o;
        try {
            o = MiniJson.asObject(MiniJson.parse(json == null ? "" : json));
        } catch (RuntimeException malformed) {
            return 0L;
        }
        if (o == null) return 0L;
        long limit = MiniJson.numLong(o, "transfer_limit", 0L);
        long used = MiniJson.numLong(o, "transfer_limit_used", 0L);
        long speed = MiniJson.numLong(o, "speed_limit", 0L);
        return limit > 0L && used >= limit && speed > 0L ? speed : 0L;
    }

    /** Refreshes the PixelDrain quota at most every 5 minutes. Network: call off the main thread. */
    static void refreshPixeldrainQuota() {
        long now = System.currentTimeMillis();
        long prev = pixeldrainCheckedAtMs.get();
        if (prev != 0L && now - prev < 5 * 60_000L) return;
        if (!pixeldrainCheckedAtMs.compareAndSet(prev, now)) return;
        try {
            long cap = parsePixeldrainCap(StreamBackend.httpGet(PIXELDRAIN_LIMITS_URL, null, 2000, 2500, 4096));
            if (cap > 0L && pixeldrainCapBytesPerSec == 0L) {
                System.out.println("Freedooom PixelDrain daily transfer used up: capped at " + (cap * 8L / 1_000_000L) + " Mbps");
            }
            pixeldrainCapBytesPerSec = cap;
        } catch (IOException | RuntimeException ignored) {
            // Keep the last known state.
        }
    }

    /** True for a capped-host copy that cannot stream at the host's current speed cap. */
    static boolean overHostSpeedCap(StreamInfo s) {
        long cap = pixeldrainCapBytesPerSec;
        if (cap <= 0L || s == null || !ParallelRangeFetcher.isConnectionCappedHost(s.url)) return false;
        if (s.is4K()) return true;
        // Bigger than 80% of the cap sustains over a 150-minute film.
        return s.fileSizeBytes > 0L && s.fileSizeBytes > cap * 8L / 10L * 9000L;
    }

    static String playbackFailure(String wanted, String actual, int width, int height, boolean seekable) {
        if (!seekable) return "This source cannot seek";
        if (!meetsVideoMinimum(width,height)) return "Video below " + (allow720p ? "720p" : "1080p");
        if (wanted != null && !wanted.isEmpty() && !wanted.equalsIgnoreCase(actual))
            return wanted + " audio could not be verified";
        return null;
    }

    static String selectedPlaybackFailure(String wanted, String selected, String decoderLanguage,
            int width, int height, int renderedWidth, int renderedHeight, boolean seekable) {
        String failure = playbackFailure(wanted, decoderLanguage, width, height, seekable);
        if (failure != null) return failure;
        if (!wanted.isEmpty() && !wanted.equals(selected)) return wanted + " audio is not selected";
        if (renderedWidth > 0 && renderedHeight > 0 && !meetsVideoMinimum(renderedWidth, renderedHeight))
            return "Rendered video below " + (allow720p ? "720p" : "1080p");
        return null;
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
            if (s.audioHintOnly) continue;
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
        list.sort(java.util.Comparator.comparingInt((StreamInfo s) -> s.score(effectivePref, originalLanguage))
            .reversed().thenComparing(s -> s.providerId).thenComparing(s -> s.url));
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

    private static boolean isAlphaNum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static boolean hasTokenIgnoreCase(String text, String token) {
        int tlen = text.length();
        int wlen = token.length();
        if (tlen < wlen) return false;
        char firstLo = token.charAt(0);
        char firstHi = (firstLo >= 'a' && firstLo <= 'z') ? (char) (firstLo - 32) : firstLo;
        for (int i = 0, limit = tlen - wlen; i <= limit; i++) {
            char c = text.charAt(i);
            if (c != firstLo && c != firstHi) continue;
            if (i > 0 && isAlphaNum(text.charAt(i - 1))) continue;
            if (i + wlen < tlen && isAlphaNum(text.charAt(i + wlen))) continue;
            if (text.regionMatches(true, i, token, 0, wlen)) return true;
        }
        return false;
    }

    /** Extracts resolution height from a URL or Stremio stream label without mistaking "1080p DS4K" for 2160p. */
    static int inferHeightFromText(String text) {
        if (text == null || text.isEmpty()) return 0;
        int bestExplicit = 0;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c < '1' || c > '7') continue;
            if (i > 0) {
                char prev = text.charAt(i - 1);
                if (prev >= '0' && prev <= '9') continue;
            }
            int num = c - '0';
            int j = i + 1;
            int maxJ = Math.min(len, i + 4);
            while (j < maxJ) {
                char d = text.charAt(j);
                if (d < '0' || d > '9') break;
                num = num * 10 + (d - '0');
                j++;
            }
            if (j < len) {
                char p = text.charAt(j);
                if ((p == 'p' || p == 'P') && (j + 1 == len || !isAlphaNum(text.charAt(j + 1)))) {
                    if (num == 2160 || num == 1440 || num == 1080 || num == 720 || num == 540 || num == 480 || num == 360) {
                        if (num > bestExplicit) bestExplicit = num;
                    }
                    i = j;
                }
            }
        }
        if (bestExplicit > 0) return bestExplicit;
        if (hasTokenIgnoreCase(text, "4k") || hasTokenIgnoreCase(text, "uhd")) return 2160;
        return 0;
    }

    /** Extracts all canonical languages mentioned as whole words in stream metadata or release names. */
    static List<String> extractLanguagesFromText(String text) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        String norm = text.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>(4);
        for (int i = 0; i < LANG_CANONICAL_NAMES.length; i++) {
            String canonical = LANG_CANONICAL_NAMES[i];
            boolean matched = hasWord(norm, LANG_CANONICAL_LOWER[i]);
            if (!matched) {
                String[] aliases = LANG_ALIAS_LISTS[i];
                for (int j = 0; j < aliases.length; j++) {
                    String alias = aliases[j];
                    // Require >=3 chars when scanning free-form release titles so 2-letter codes like "hi"/"en"/"pa" don't false-match
                    boolean exactOnly = alias.length() <= 2;
                    if (exactOnly ? norm.equals(alias) || (norm.length() > alias.length() && norm.startsWith(alias)
                                    && (norm.charAt(alias.length()) == '-' || norm.charAt(alias.length()) == '_'))
                                  : hasWord(norm, alias)) {
                        matched = true;
                        break;
                    }
                }
            }
            if (matched) out.add(canonical);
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
    static final int SCRAMBLE_XOR_KEY = 0xA5;
    /** Returned by {@link #findScrambledPayload} for a PNG wrapper that carries no media. */
    static final int SCRAMBLED_EMPTY = -1;

    /**
     * LE MOVIE wraps each fMP4/TS segment in a real PNG and XORs the media after IEND
     * with 0xA5. Returns the payload offset, {@link #SCRAMBLED_EMPTY} when the whole
     * segment was read and nothing follows IEND (a gap in the upload), or 0 otherwise.
     */
    static int findScrambledPayload(byte[] data, int len, boolean complete) {
        if (data == null || len < 20 || (data[0] & 0xFF) != 0x89 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G') {
            return 0;
        }
        int offset = 8;
        while (offset + 12 <= len) {
            long size = ((data[offset] & 0xFFL) << 24) | ((data[offset + 1] & 0xFFL) << 16)
                | ((data[offset + 2] & 0xFFL) << 8) | (data[offset + 3] & 0xFFL);
            if (size > len - offset - 12) return 0;
            boolean end = data[offset + 4] == 'I' && data[offset + 5] == 'E' && data[offset + 6] == 'N' && data[offset + 7] == 'D';
            offset += (int) size + 12;
            if (!end) continue;
            if (offset >= len) return complete ? SCRAMBLED_EMPTY : 0;
            int k = SCRAMBLE_XOR_KEY;
            if (offset + 8 <= len) {
                int b4 = (data[offset + 4] ^ k) & 0xFF, b5 = (data[offset + 5] ^ k) & 0xFF;
                int b6 = (data[offset + 6] ^ k) & 0xFF, b7 = (data[offset + 7] ^ k) & 0xFF;
                String box = new String(new char[]{(char) b4, (char) b5, (char) b6, (char) b7});
                if ("ftyp".equals(box) || "styp".equals(box) || "moof".equals(box) || "sidx".equals(box)) return offset;
            }
            if (((data[offset] ^ k) & 0xFF) == 0x47 && (offset + 188 >= len || ((data[offset + 188] ^ k) & 0xFF) == 0x47)) {
                return offset;
            }
            return 0;
        }
        return 0;
    }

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
        if (url.toLowerCase(Locale.ROOT).contains("macdn.aoneroom.com")) return true;
        if (AD_HOST_NOISE.matcher(url).find() || ASSET_NOISE.matcher(url).find()) return true;
        if (DIRECT_VIDEO_EXT.matcher(url).find()) {
            // Direct movie files can be titled "Pixels", "Thumbelina", "The Vast of Night", etc.
            return DIRECT_VIDEO_DIR_NOISE.matcher(url).find();
        }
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
        if (preferredLanguage == null || preferredLanguage.isEmpty()) return null;
        String direct = LANG_EXACT_ISO.get(preferredLanguage);
        if (direct != null) return direct;
        return LANG_EXACT_ISO.get(preferredLanguage.trim().toLowerCase(Locale.ROOT));
    }

    static String canonicalLanguage(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String direct = LANG_EXACT_CANONICAL.get(raw);
        if (direct != null) return direct;
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty() || "und".equals(norm) || "original".equals(norm) || "default".equals(norm)) return null;
        direct = LANG_EXACT_CANONICAL.get(norm);
        if (direct != null) return direct;
        for (int i = 0; i < LANG_CANONICAL_NAMES.length; i++) {
            String[] aliases = LANG_ALIAS_LISTS[i];
            for (int j = 0; j < aliases.length; j++) {
                if (hasWord(norm, aliases[j])) return LANG_CANONICAL_NAMES[i];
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
            if ("AUDIO".equalsIgnoreCase(type)) {
                String track = trackLanguage(lang,name);
                if (track != null) audio.add(track);
            }
            else if ("SUBTITLES".equalsIgnoreCase(type) && !combined.isEmpty()) subs.add(combined);
        }
        StreamInfo info = new StreamInfo(url, headers, maxW, maxH, maxBw, master,
            new ArrayList<>(audio), new ArrayList<>(subs), "", "", true);
        return audio.isEmpty() ? info.withHints(inferLanguageFromUrl(url), 0) : info;
    }

    /** Only representations of a video set contribute dimensions, never subtitle or thumbnail images. */
    static StreamInfo parseDash(String url, Map<String,String> headers, InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while (out.size() < 512 * 1024 && (n = in.read(buf)) > 0) out.write(buf, 0, n);
        String xml = new String(out.toByteArray(), StandardCharsets.UTF_8);
        if (!xml.contains("<MPD") || xml.contains("<!DOCTYPE")) return null;
        int width = 0, height = 0;
        long bandwidth = 0;
        Set<String> audio = new LinkedHashSet<>(), subtitles = new LinkedHashSet<>();
        try {
            javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setExpandEntityReferences(false);
            javax.xml.parsers.DocumentBuilder parser = factory.newDocumentBuilder();
            parser.setEntityResolver((publicId, systemId) -> { throw new org.xml.sax.SAXException("External entity"); });
            org.w3c.dom.Element root = parser.parse(new org.xml.sax.InputSource(new java.io.StringReader(xml))).getDocumentElement();
            if (!"MPD".equals(root.getLocalName())) return null;
            org.w3c.dom.NodeList sets = root.getElementsByTagNameNS("*", "AdaptationSet");
            for (int i = 0; i < sets.getLength(); i++) {
                org.w3c.dom.Element set = (org.w3c.dom.Element) sets.item(i);
                org.w3c.dom.NodeList reps = set.getElementsByTagNameNS("*", "Representation");
                for (int j = 0; j < reps.getLength(); j++) {
                    org.w3c.dom.Element rep = (org.w3c.dom.Element) reps.item(j);
                    String type = set.getAttribute("contentType");
                    if (type.isEmpty()) type = dashAttribute(rep, set, "mimeType");
                    String lang = trackLanguage(dashAttribute(rep, set, "lang"), null);
                    if (type.startsWith("audio") && lang != null) audio.add(lang);
                    if (type.startsWith("text") && lang != null) subtitles.add(lang);
                    if (!type.startsWith("video")) continue;
                    try {
                        int w = Integer.parseInt(dashAttribute(rep, set, "width"));
                        int h = Integer.parseInt(dashAttribute(rep, set, "height"));
                        if (w <= 0 || h <= 0 || w > 8192 || h > 4320) continue;
                        if ((long) w * h > (long) width * height) { width = w; height = h; }
                        bandwidth = Math.max(bandwidth, Long.parseLong(rep.getAttribute("bandwidth")));
                    } catch (NumberFormatException ignored) {}
                }
            }
        } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException incomplete) {
            // A large manifest can exceed the inspection cap. Never promote partial track evidence.
            if (out.size() < 512 * 1024) return null;
        }
        return new StreamInfo(url, headers, width, height, bandwidth, true, new ArrayList<>(audio),
            new ArrayList<>(subtitles), "", "", false, true, "", "", 0L)
            .withHints(inferLanguageFromUrl(url), inferHeightFromUrl(url));
    }

    private static String dashAttribute(org.w3c.dom.Element rep, org.w3c.dom.Element set, String name) {
        return rep.hasAttribute(name) ? rep.getAttribute(name) : set.getAttribute(name);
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
        return probeSeek(url, headers, length, timeoutMs) == SeekStatus.VERIFIED;
    }

    // Split the existing probe budget across two attempts. A 206 alone proves
    // nothing until we have the exact Content-Range and all 128 requested bytes.
    static SeekStatus probeSeek(String url, Map<String, String> headers, long length, int timeoutMs) {
        if (length <= 65536L || timeoutMs <= 0) return SeekStatus.UNKNOWN;
        long started = System.nanoTime();
        for (int attempt = 0; attempt < 2; attempt++) {
            int left = timeoutMs - (int) ((System.nanoTime() - started) / 1_000_000L);
            if (left <= 0 || Thread.currentThread().isInterrupted()) break;
            int limit = attempt == 0 ? Math.max(1, left / 2) : left;
            try {
                return readRange(url, headers, length, length / 2, 128, limit) == null
                    ? SeekStatus.REJECTED : SeekStatus.VERIFIED;
            } catch (java.net.ProtocolException stop) {
                break;
            } catch (IOException transientFailure) {
                // Retry a timeout, truncated body or transient upstream error once.
            }
        }
        return SeekStatus.UNKNOWN;
    }

    private static byte[] readRange(String url, Map<String, String> headers, long length,
                                    long offset, int count, int timeoutMs) throws IOException {
        if (offset < 0 || count < 1 || offset > length - count || Thread.currentThread().isInterrupted()) return null;
        long end = offset + count - 1;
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
            int status = conn.getResponseCode();
            if (status == 429 || conn.getHeaderField("Retry-After") != null && status == 503)
                throw new java.net.ProtocolException("Range probe throttled");
            if (status == 408 || status >= 500) throw new IOException("Temporary range error");
            if (status != 206) return null;
            String expected = "bytes " + offset + "-" + end + "/" + length;
            if (!expected.equalsIgnoreCase(conn.getHeaderField("Content-Range"))) return null;
            try (InputStream in = conn.getInputStream()) {
                byte[] bytes = new byte[count];
                int read = 0;
                while (read < bytes.length) {
                    int n = in.read(bytes, read, bytes.length - read);
                    if (n <= 0) throw new java.io.EOFException("Short range response");
                    read += n;
                }
                return bytes;
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static final int MP4_TRACK_HEAD_BYTES = 16384;
    static final int MP4_MAX_TRACKS = 16;

    /**
     * A large moov (MovieBox CDN files carry ~10MB of sample tables) runs past the 64KB read,
     * so later tracks' language and codec are never seen. Walks moov's children with small
     * range reads and returns a compact moov made of the first 16KB of each trak (tkhd, mdhd,
     * hdlr and stsd all sit there), or null when the moov is already whole in buf.
     */
    static byte[] fetchMp4TrackHeaders(String url, Map<String, String> headers, long length,
                                       byte[] buf, int len, long base, int timeoutMs) {
        int pos = 0;
        long moovSize = -1;
        int moovHeader = 8;
        while (pos + 8 <= len) {
            long sz = readBigEndianUint(buf, pos, pos + 4);
            int hl = 8;
            if (sz == 1 && pos + 16 <= len) { sz = readBigEndianUint(buf, pos + 8, pos + 16); hl = 16; }
            if (sz < hl) return null;
            if (isFourCc(buf, pos + 4, 'm', 'o', 'o', 'v')) { moovSize = sz; moovHeader = hl; break; }
            if (sz >= len - pos) return null;
            pos += (int) sz;
        }
        if (moovSize < 0 || pos + moovSize <= len) return null;
        long moovStart = base + pos;
        long moovEnd = Math.min(length, moovStart + moovSize);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        long child = moovStart + moovHeader;
        int fetches = 0, traks = 0;
        long deadline = System.currentTimeMillis() + Math.max(1500, timeoutMs * 2L);
        try {
            while (child + 8 <= moovEnd && traks < MP4_MAX_TRACKS) {
                byte[] box;
                int boxLen;
                long rel = child - base;
                if (rel >= 0 && rel + 8 <= len) {
                    box = buf;
                    boxLen = len;
                } else {
                    if (++fetches > MP4_MAX_TRACKS + 4 || System.currentTimeMillis() > deadline) break;
                    int count = (int) Math.min(MP4_TRACK_HEAD_BYTES, moovEnd - child);
                    box = readRange(url, headers, length, child, count, timeoutMs);
                    if (box == null) break;
                    boxLen = box.length;
                    rel = 0;
                }
                int r = (int) rel;
                long sz = readBigEndianUint(box, r, r + 4);
                if (sz == 1 && r + 16 <= boxLen) sz = readBigEndianUint(box, r + 8, r + 16);
                if (sz < 8) break;
                if (isFourCc(box, r + 4, 't', 'r', 'a', 'k')) {
                    int have = (int) Math.min(sz, Math.min((long) MP4_TRACK_HEAD_BYTES, boxLen - r));
                    if (have < (int) Math.min(sz, MP4_TRACK_HEAD_BYTES) && box == buf) {
                        // Starts inside buf but continues past it: re-read its head on its own.
                        if (++fetches > MP4_MAX_TRACKS + 4) break;
                        int count = (int) Math.min(Math.min(sz, MP4_TRACK_HEAD_BYTES), moovEnd - child);
                        byte[] more = readRange(url, headers, length, child, count, timeoutMs);
                        if (more != null) { box = more; r = 0; have = more.length; }
                    }
                    if (have >= 8 && readBigEndianUint(box, r, r + 4) != 1) {
                        byte[] chunk = java.util.Arrays.copyOfRange(box, r, r + have);
                        chunk[0] = (byte) (have >>> 24); chunk[1] = (byte) (have >>> 16);
                        chunk[2] = (byte) (have >>> 8); chunk[3] = (byte) have;
                        out.write(chunk, 0, chunk.length);
                        traks++;
                    }
                }
                child += sz;
            }
        } catch (IOException ignored) {
            // Use whatever tracks were read.
        }
        if (traks == 0) return null;
        byte[] body = out.toByteArray();
        byte[] moov = new byte[8 + body.length];
        int total = moov.length;
        moov[0] = (byte) (total >>> 24); moov[1] = (byte) (total >>> 16);
        moov[2] = (byte) (total >>> 8); moov[3] = (byte) total;
        moov[4] = 'm'; moov[5] = 'o'; moov[6] = 'o'; moov[7] = 'v';
        System.arraycopy(body, 0, moov, 8, body.length);
        return moov;
    }

    // For MP4 files written without fast-start, mdat can precede moov by many GB.
    // Jump to the next box using the declared media length, never scan the payload.
    static long mp4MetadataOffset(byte[] head, int size, long length) {
        for (int pos = 0; pos + 8 <= size;) {
            if (isFourCc(head, pos + 4, 'm', 'o', 'o', 'v')) return -1;
            long box = readBigEndianUint(head, pos, pos + 4);
            if (box == 1 && pos + 16 <= size) box = readBigEndianUint(head, pos + 8, pos + 16);
            if (box < 8 || box > length - pos) return -1;
            if (box >= size - pos) {
                return isFourCc(head, pos + 4, 'm', 'd', 'a', 't') && length - pos - box >= 8 ? pos + box : -1;
            }
            pos += (int) box;
        }
        return -1;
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
            String origHost = new URL(url).getHost();
            boolean crossHost = false;
            for (int hop = 0; hop < 4; hop++) {
                URL cur = new URL(currentUrl);
                if (!crossHost && origHost != null && cur.getHost() != null
                        && !origHost.equalsIgnoreCase(cur.getHost())) {
                    crossHost = true;
                }
                conn = (HttpURLConnection) cur.openConnection();
                conn.setRequestMethod("HEAD");
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setInstanceFollowRedirects(false);
                for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
                    if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                        if (crossHost && ("cookie".equalsIgnoreCase(entry.getKey()) || "authorization".equalsIgnoreCase(entry.getKey()))) {
                            continue;
                        }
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
        boolean checkDash = isDash(url);
        boolean checkHls = !checkDash && (forceHls || isHls(url));
        HttpURLConnection conn = null;
        try {
            String currentUrl = url;
            String origHost = new URL(url).getHost();
            boolean crossHost = false;
            for (int hop = 0; hop < 5; hop++) {
                URL cur = new URL(currentUrl);
                if (!crossHost && origHost != null && cur.getHost() != null
                        && !origHost.equalsIgnoreCase(cur.getHost())) {
                    crossHost = true;
                }
                conn = (HttpURLConnection) cur.openConnection();
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setInstanceFollowRedirects(false);
                for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
                    if (entry.getValue() != null && !entry.getValue().isEmpty()) {
                        if (crossHost && ("cookie".equalsIgnoreCase(entry.getKey()) || "authorization".equalsIgnoreCase(entry.getKey()))) {
                            continue;
                        }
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
                boolean directVideoCt = ctl.startsWith("video/") || "application/octet-stream".equals(ctl);
                if (ctl.contains("mpegurl") || (checkHls && !ctl.contains("dash+xml") && !directVideoCt)) {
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
                        return parseDash(currentUrl, safeHeaders, in);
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
                    SeekStatus seek = SeekStatus.REJECTED;
                    String dispName = extractDispositionFilename(conn.getHeaderField("Content-Disposition"));
                    long contentLen = parseHeaderContentLength(conn);
                    boolean isMkv = total >= 4 && head[0] == 0x1A && head[1] == 0x45
                        && head[2] == (byte) 0xDF && head[3] == (byte) 0xA3;
                    boolean isMp4 = total >= 8 && ((head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p')
                        || (head[4] == 'm' && head[5] == 'o' && head[6] == 'o' && head[7] == 'v'));
                    if (isMkv || isMp4) {
                        // Read up to 64KB (already fetched by Range: bytes=0-65535) to verify real container dims & audio
                        while (total < head.length && (n = in.read(head, total, head.length - total)) > 0) {
                            total += n;
                        }
                    }
                    // Finish the header read before opening a second connection on busy hosts.
                    if (code == 206) {
                        seek = probeSeek(currentUrl, safeHeaders, contentLen, Math.min(timeoutMs, 4000));
                    }
                    if (isMkv || isMp4) {
                        byte[] trackBoxes = null;
                        if (isMp4 && seek == SeekStatus.VERIFIED) {
                            long base = 0L;
                            long offset = mp4MetadataOffset(head, total, contentLen);
                            if (offset >= 0) {
                                int count = (int) Math.min(65536L, contentLen - offset);
                                try {
                                    byte[] metadata = readRange(currentUrl, safeHeaders, contentLen, offset, count, Math.min(timeoutMs, 2000));
                                    if (metadata != null) {
                                        head = metadata;
                                        total = metadata.length;
                                        base = offset;
                                    }
                                } catch (IOException ignored) {
                                    // Optional tail metadata. Keep the playable header.
                                }
                            }
                            trackBoxes = fetchMp4TrackHeaders(currentUrl, safeHeaders, contentLen, head, total, base,
                                Math.min(timeoutMs, 2000));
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
                        MkvMeta meta = isMkv ? parseMatroskaTracks(head, total)
                            : trackBoxes != null ? parseMp4Meta(trackBoxes, trackBoxes.length) : parseMp4Meta(head, total);
                        if (meta != null && (meta.width > 0 || meta.height > 0 || !meta.audioLanguages.isEmpty()
                                || !meta.undecodableAudio.isEmpty())) {
                            if (!meta.undecodableAudio.isEmpty()) {
                                System.out.println("Freedooom audio check: " + meta.undecodableAudio
                                    + " not decodable on this device, playable " + meta.audioLanguages
                                    + " (" + new URL(currentUrl).getHost() + ")");
                            }
                            int h = meta.height > 0 ? meta.height : inferHeightFromUrl(currentUrl);
                            return new StreamInfo(currentUrl, safeHeaders, meta.width, h, 0, false,
                                meta.audioLanguages, meta.subtitleLanguages, "", "", false, false, "", dispName, contentLen,
                                meta.width > 0 && meta.height > 0, seek, meta.undecodableAudio, false, meta.audioTracks);
                        }
                    }
                    boolean isMpd = textHead.contains("<MPD");
                    int h = inferHeightFromUrl(currentUrl);
                    return new StreamInfo(currentUrl, safeHeaders, 0, h, 0, isMpd, Collections.emptyList(),
                        Collections.emptyList(), "", "", false, isMpd, "", dispName, contentLen, false, isMpd ? SeekStatus.VERIFIED : seek, Collections.emptyMap(), false)
                        .withHints(inferLanguageFromUrl(currentUrl), 0);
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
        /** Audio languages with at least one track this device can decode. */
        final List<String> audioLanguages;
        final List<String> subtitleLanguages;
        /** Audio languages present only on undecodable tracks, mapped to the codec name ("English" -> "DTS"). */
        final Map<String, String> undecodableAudio;
        final Map<String, AudioTrack> audioTracks;

        MkvMeta(int width, int height, List<String> audioLanguages, List<String> subtitleLanguages) {
            this(width, height, audioLanguages, subtitleLanguages, Collections.emptyMap());
        }

        MkvMeta(int width, int height, List<String> audioLanguages, List<String> subtitleLanguages,
                Map<String, String> undecodableAudio) {
            this(width, height, audioLanguages, subtitleLanguages, undecodableAudio, Collections.emptyMap());
        }

        MkvMeta(int width, int height, List<String> audioLanguages, List<String> subtitleLanguages,
                Map<String, String> undecodableAudio, Map<String, AudioTrack> audioTracks) {
            this.audioTracks = audioTracks;
            this.width = width;
            this.height = height;
            this.audioLanguages = audioLanguages;
            this.subtitleLanguages = subtitleLanguages;
            this.undecodableAudio = undecodableOnly(undecodableAudio, audioLanguages);
        }
    }

    /** Sorts one tagged audio track into the playable list or the undecodable map by whether its codec decodes here. */
    private static void addAudioTrack(String label, String mime, List<String> playable, Map<String, String> undecodable,
                                      Map<String, AudioTrack> tracks, int channels, boolean secondary) {
        if (label == null || label.isEmpty()) return;
        if (canDecodeAudio(mime)) {
            if (!playable.contains(label)) playable.add(label);
            tracks.merge(label, new AudioTrack(mime, channels, secondary), AudioTrack::better);
        } else if (!undecodable.containsKey(label)) {
            undecodable.put(label, audioCodecName(mime));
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
            // SeekID contains a reference to Tracks, not the actual element. FFmpeg often
            // writes a CRC-32 or Void before the first TrackEntry in the real Tracks element.
            if (idx >= 3 && buf[idx - 3] == 0x53 && (buf[idx - 2] & 255) == 0xAB && (buf[idx - 1] & 255) == 0x84) continue;
            if (pos >= len) continue;
            int first = buf[pos] & 255;
            if (first != 0xAE && first != 0xBF && first != 0xEC) continue;
            int end = (int) Math.min(len, pos + sz[0]);
            int vw = 0, vh = 0;
            List<String> audios = new ArrayList<>();
            List<String> subs = new ArrayList<>();
            Map<String, String> undecodable = new LinkedHashMap<>();
            Map<String, AudioTrack> tracks = new LinkedHashMap<>();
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
                    String trackName = "";
                    String codecId = "";
                    int channels = 0;
                    boolean secondary = false;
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
                        } else if (tid[0] == 0x536EL && te > ts && te - ts <= 256) {
                            trackName = new String(buf, ts, te - ts, StandardCharsets.UTF_8);
                        } else if (tid[0] == 0x86L && te > ts && (te - ts) <= 64) { // CodecID (A_EAC3, A_DTS, ...)
                            codecId = new String(buf, ts, te - ts, StandardCharsets.US_ASCII).replace("\0", "").trim();
                        } else if (tid[0] == 0x55AFL || tid[0] == 0x55ACL) { // Commentary / visual description
                            secondary |= readBigEndianUint(buf, ts, te) != 0;
                        } else if (tid[0] == 0xE1L) { // Audio
                            for (int p = ts; p < te;) {
                                long[] id = readEbmlVint(buf, te, p, true);
                                if (id == null) break;
                                long[] size = readEbmlVint(buf, te, (int) id[1], false);
                                if (size == null || size[0] > te - size[1]) break;
                                p = (int) (size[1] + size[0]);
                                if (id[0] == 0x9FL && size[0] <= 4) {
                                    long count = readBigEndianUint(buf, (int) size[1], p);
                                    if (count > 0 && count <= 32) channels = (int) count;
                                }
                            }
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
                    String label = trackLanguage(langRaw, trackName);
                    if (label == null && !langRaw.isEmpty() && !"und".equalsIgnoreCase(langRaw)) label = langRaw;
                    if (label != null) {
                        if (trackType == 2) addAudioTrack(label, matroskaAudioMime(codecId), audios, undecodable,
                            tracks, channels, secondary || trackName.toLowerCase(Locale.ROOT).contains("commentary"));
                        else if (trackType == 17 && !subs.contains(label)) subs.add(label);
                    }
                }
                pos = bodyEnd;
            }
            if (vw > 0 || vh > 0 || !audios.isEmpty() || !subs.isEmpty() || !undecodable.isEmpty()) {
                return new MkvMeta(vw, vh, audios, subs, undecodable, tracks);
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
        Map<String, String> undecodable = new LinkedHashMap<>();
        Map<String, AudioTrack> tracks = new LinkedHashMap<>();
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
                        String sampleEntry = "";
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
                                    } else if (isFourCc(buf, mp + 4, 'm', 'i', 'n', 'f')) {
                                        sampleEntry = mp4SampleEntryType(buf, mp + 8, mend);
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
                            if ("soun".equals(handler)) addAudioTrack(label, mp4AudioMime(sampleEntry), audios, undecodable, tracks, 0, false);
                            else if (("sbtl".equals(handler) || "text".equals(handler)) && !subs.contains(label)) subs.add(label);
                        }
                    }
                    p = tend;
                }
                break;
            }
            pos = boxEnd;
        }
        if (vw > 0 || vh > 0 || !audios.isEmpty() || !subs.isEmpty() || !undecodable.isEmpty()) {
            return new MkvMeta(vw, vh, audios, subs, undecodable, tracks);
        }
        return null;
    }

    /** Reads the first sample-entry type of minf/stbl/stsd ("mp4a", "ec-3", "dtsc"...), or "" when it is not in range. */
    static String mp4SampleEntryType(byte[] buf, int start, int end) {
        int p = start;
        while (p + 8 <= end) {
            long sz = readBigEndianUint(buf, p, p + 4);
            if (sz < 8) return "";
            int boxEnd = (int) Math.min((long) end, p + sz);
            if (isFourCc(buf, p + 4, 's', 't', 'b', 'l')) {
                return mp4SampleEntryType(buf, p + 8, boxEnd);
            }
            // stsd: header(8) + version/flags(4) + entry count(4), then the first entry's size(4) and type(4)
            if (isFourCc(buf, p + 4, 's', 't', 's', 'd') && p + 24 <= boxEnd) {
                return new String(buf, p + 20, 4, StandardCharsets.ISO_8859_1);
            }
            p = boxEnd;
        }
        return "";
    }

    private static boolean isFourCc(byte[] b, int off, char c0, char c1, char c2, char c3) {
        return off + 4 <= b.length && b[off] == c0 && b[off + 1] == c1 && b[off + 2] == c2 && b[off + 3] == c3;
    }
}
