package com.freedooom.tv;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Canonical identity for movies, TV series, anime episodes, and adaptations. */
final class MediaIdentity {
    final String mediaType;
    final String imdbId;
    final String tmdbId;
    final String title;
    final String year;
    final String edition;
    final int season;
    final int episode;
    final String originalLanguage;
    final String requestedLanguage;
    /** Catalog running time in minutes (0 = unknown). Used to reject files that belong to a different film. */
    final int runtimeMinutes;

    MediaIdentity(String mediaType, String imdbId, String tmdbId, String title, String year,
                  String edition, int season, int episode, String originalLanguage, String requestedLanguage) {
        this(mediaType, imdbId, tmdbId, title, year, edition, season, episode, originalLanguage, requestedLanguage, 0);
    }

    MediaIdentity(String mediaType, String imdbId, String tmdbId, String title, String year,
                  String edition, int season, int episode, String originalLanguage, String requestedLanguage,
                  int runtimeMinutes) {
        this.mediaType = "series".equalsIgnoreCase(mediaType) ? "series" : "movie";
        this.imdbId = cleanImdb(imdbId);
        this.tmdbId = cleanTmdb(tmdbId);
        this.title = title != null ? title.trim() : "";
        this.year = year != null ? year.trim() : "";
        this.edition = edition != null ? edition.trim() : "";
        this.season = "series".equals(this.mediaType) ? Math.max(0, season) : 0;
        this.episode = "series".equals(this.mediaType) ? Math.max(0, episode) : 0;
        String canonOrig = StreamSniffer.canonicalLanguage(originalLanguage);
        this.originalLanguage = canonOrig != null ? canonOrig : "";
        String req = requestedLanguage != null ? requestedLanguage.trim() : "";
        this.requestedLanguage = req.isEmpty() ? "Original" : req;
        this.runtimeMinutes = runtimeMinutes >= 20 && runtimeMinutes <= 600 ? runtimeMinutes : 0;
    }

    private static final Pattern RUNTIME_HM_RE = Pattern.compile("(?i)^\\s*([0-9]{1,2})\\s*h(?:ours?|rs?)?\\s*(?:([0-9]{1,2})\\s*m(?:in(?:utes?|s)?)?)?\\s*$");
    private static final Pattern RUNTIME_MIN_RE = Pattern.compile("(?i)^\\s*([0-9]{1,3})\\s*(?:m|min|mins|minutes)?\\s*$");

    /** Parses catalog runtimes such as "156 min", "156", "2h 36m" or "2h". Returns 0 when unknown. */
    static int parseRuntimeMinutes(String raw) {
        if (raw == null) return 0;
        Matcher hm = RUNTIME_HM_RE.matcher(raw);
        if (hm.matches()) {
            int mins = Integer.parseInt(hm.group(1)) * 60 + (hm.group(2) != null ? Integer.parseInt(hm.group(2)) : 0);
            return mins >= 20 && mins <= 600 ? mins : 0;
        }
        Matcher m = RUNTIME_MIN_RE.matcher(raw);
        if (!m.matches()) return 0;
        int mins = Integer.parseInt(m.group(1));
        return mins >= 20 && mins <= 600 ? mins : 0;
    }

    static String cleanImdb(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        return s.matches("tt[0-9]{5,12}") ? s : "";
    }

    static String cleanTmdb(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("tmdb:")) s = s.substring(5);
        return s.matches("[1-9][0-9]{0,9}") ? s : "";
    }

    boolean isSeries() {
        return "series".equals(mediaType);
    }

    boolean hasEpisode() {
        return isSeries() && episode > 0;
    }

    boolean wantsSpecificLanguage() {
        return !"Original".equalsIgnoreCase(requestedLanguage);
    }

    /** Stable base identifier isolating adaptations/remakes (e.g. One Piece 1999 tt0388629 vs 2023 tt11737520). */
    String canonicalTitleId() {
        if (!imdbId.isEmpty()) return imdbId;
        if (!tmdbId.isEmpty()) return "tmdb:" + tmdbId;
        String slug = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return slug + (year.isEmpty() ? "" : "-" + year);
    }

    /** Unique progress key incorporating media type, stable ID, edition, season, and episode. */
    String progressKey() {
        StringBuilder sb = new StringBuilder();
        sb.append(mediaType).append(':').append(canonicalTitleId());
        if (!edition.isEmpty()) {
            sb.append(':').append(edition.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_"));
        }
        if (isSeries() && episode > 0) {
            sb.append(":s").append(season).append('e').append(episode);
        }
        return sb.toString();
    }

    /** Legacy movie progress key (`tmdb:<id>`) kept for seamless migration from older builds. */
    String legacyMovieKey() {
        if (isSeries()) return "";
        return !tmdbId.isEmpty() ? ("tmdb:" + tmdbId) : imdbId;
    }

    /** Show-level key used to remember a working backend across consecutive episodes of the same series. */
    String rememberedKey() {
        String langKey = requestedLanguage.toLowerCase(Locale.ROOT);
        return mediaType + ":" + canonicalTitleId()
            + (edition.isEmpty() ? "" : ":" + edition.toLowerCase(Locale.ROOT))
            + "|" + langKey;
    }

    /** Stremio stream resource ID (`tt1234567` for movies, `tt1234567:1:2` for episodes). */
    String stremioId() {
        if (imdbId.isEmpty()) return "";
        if (isSeries()) {
            if (episode <= 0) return "";
            return imdbId + ":" + season + ":" + episode;
        }
        return imdbId;
    }

    String displayTitle() {
        if (!isSeries() || episode <= 0) return title;
        String epTag = season == 0 ? ("Special E" + episode) : ("S" + season + " E" + episode);
        return title.isEmpty() ? epTag : (title + " · " + epTag);
    }

    MediaIdentity withOriginalLanguage(String orig) {
        String canon = StreamSniffer.canonicalLanguage(orig);
        if (canon == null || canon.equals(originalLanguage)) return this;
        return new MediaIdentity(mediaType, imdbId, tmdbId, title, year, edition, season, episode, canon, requestedLanguage,
            runtimeMinutes);
    }

    MediaIdentity withIds(String nextImdb, String nextTmdb) {
        String i = !imdbId.isEmpty() ? imdbId : cleanImdb(nextImdb);
        String t = !tmdbId.isEmpty() ? tmdbId : cleanTmdb(nextTmdb);
        if (i.equals(imdbId) && t.equals(tmdbId)) return this;
        return new MediaIdentity(mediaType, i, t, title, year, edition, season, episode, originalLanguage, requestedLanguage,
            runtimeMinutes);
    }

    // ---- Wrong-film guard -------------------------------------------------------------------
    // Stremio add-ons sometimes attach a different film to an IMDb id (for example a "Don't Say
    // Good Luck" 4K encode listed under "Don't Trouble the Trouble"). Such a file can still carry
    // the requested dub track, so audio checks alone do not catch it. The file's own container
    // title and running time do.

    private static final Pattern YEAR_RE = Pattern.compile("(?:^|[^0-9])((?:19|20)[0-9]{2})(?=[^0-9]|$)");
    private static final Pattern JUNK_TAG_RE = Pattern.compile(
        "(?i)(?:www\\.|https?:|\\.(?:com|net|org|in|ms|foo|xyz|me|to|io|cc|lol|vip)\\b|telegram|@|download|encoded|uploaded|join\\b|visit\\b)");
    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
        "the", "a", "an", "of", "and", "in", "on", "to", "for", "with", "at", "by"));

    enum Verdict { MATCH, MISMATCH, UNKNOWN }

    private static String stripAccents(String text) {
        if (text == null || text.isEmpty()) return "";
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
    }

    static Set<String> titleTokens(String text) {
        Set<String> out = new HashSet<>();
        if (text == null) return out;
        String norm = stripAccents(text).toLowerCase(Locale.ROOT)
            .replace("&", " and ")
            .replaceAll("['\u2019`]", "")
            .replaceAll("[^a-z0-9]+", " ")
            .trim();
        if (norm.isEmpty()) return out;
        for (String t : norm.split(" ")) {
            if (t.isEmpty() || STOP_WORDS.contains(t)) continue;
            switch (t) {
                case "ii": t = "2"; break;
                case "iii": t = "3"; break;
                case "iv": t = "4"; break;
                case "v": t = "5"; break;
                case "vi": t = "6"; break;
                case "vii": t = "7"; break;
                case "viii": t = "8"; break;
                case "ix": t = "9"; break;
                case "x": t = "10"; break;
                case "xi": t = "11"; break;
                case "xii": t = "12"; break;
                default: break;
            }
            out.add(t);
        }
        return out;
    }

    /** Compares an embedded container title such as "Don't Say Good Luck (2026)" against this title. */
    Verdict containerTitleVerdict(String containerTitle) {
        if (containerTitle == null || title.isEmpty()) return Verdict.UNKNOWN;
        String tag = containerTitle.replace('_', ' ').replace('.', ' ').trim();
        if (tag.length() < 3 || tag.length() > 160 || JUNK_TAG_RE.matcher(containerTitle).find()) return Verdict.UNKNOWN;
        // Only trust tags that name a film with its year; free-text tags are usually site banners.
        Matcher ym = YEAR_RE.matcher(tag);
        int yearStart = -1;
        while (ym.find()) {
            if (ym.start(1) > 0) yearStart = ym.start(1);
        }
        if (yearStart <= 0) return Verdict.UNKNOWN;
        String namePart = tag.substring(0, yearStart).replaceAll("[\\s(\\[{\\-:]+$", "").trim();
        String asciiName = stripAccents(namePart);
        int latin = 0;
        for (int i = 0; i < asciiName.length(); i++) {
            char c = asciiName.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) latin++;
        }
        if (latin < 2) return Verdict.UNKNOWN;
        Set<String> want = titleTokens(title);
        Set<String> got = titleTokens(namePart);
        if (want.isEmpty() || got.isEmpty()) return Verdict.UNKNOWN;
        if (got.containsAll(want)) {
            for (String t : got) {
                if (!want.contains(t) && t.matches("[0-9]+")) return Verdict.MISMATCH;
            }
            return Verdict.MATCH;
        }
        Set<String> union = new HashSet<>(want);
        union.addAll(got);
        int common = 0;
        for (String t : want) if (got.contains(t)) common++;
        double jaccard = common / (double) union.size();
        if (jaccard >= 0.6) return Verdict.MATCH;
        if (jaccard < 0.34) return Verdict.MISMATCH;
        return Verdict.UNKNOWN;
    }

    /** Year named in an embedded container title, or 0. */
    static int containerTitleYear(String containerTitle) {
        if (containerTitle == null) return 0;
        Matcher ym = YEAR_RE.matcher(containerTitle.replace('_', ' ').replace('.', ' '));
        int year = 0;
        while (ym.find()) {
            if (ym.start(1) > 0) year = Integer.parseInt(ym.group(1));
        }
        return year;
    }

    /** Compares a file's running time with the catalog runtime. Theatrical, OTT and extended cuts stay well inside the band. */
    Verdict runtimeVerdict(long durationSec) {
        if (runtimeMinutes <= 0 || durationSec <= 0L) return Verdict.UNKNOWN;
        double fileMin = durationSec / 60.0;
        double ratio = fileMin / runtimeMinutes;
        double diff = Math.abs(fileMin - runtimeMinutes);
        if ((ratio < 0.7 || ratio > 1.5) && diff >= 20.0) return Verdict.MISMATCH;
        return Verdict.MATCH;
    }

    /**
     * Returns why a probed movie file is a different film, or null when it may be this one.
     * A matching embedded title wins over a runtime disagreement (catalog runtimes can be wrong),
     * unless its embedded year names a different release (remake or sequel years apart);
     * a mismatching title is trusted only when the runtime does not vouch for the file.
     */
    String wrongFilmReason(String containerTitle, long durationSec) {
        if (isSeries()) return null;
        int tagYear = containerTitleYear(containerTitle);
        int wantYear = year.length() >= 4 && year.substring(0, 4).matches("[0-9]{4}") ? Integer.parseInt(year.substring(0, 4)) : 0;
        Verdict t = containerTitleVerdict(containerTitle);
        if (t == Verdict.MATCH) {
            if (tagYear > 0 && wantYear > 0 && Math.abs(tagYear - wantYear) >= 3) {
                return "file is titled \"" + containerTitle.trim() + "\"";
            }
            return null;
        }
        Verdict r = runtimeVerdict(durationSec);
        if (r == Verdict.MISMATCH) {
            return "runtime " + Math.round(durationSec / 60.0) + " min vs " + runtimeMinutes + " min";
        }
        if (t == Verdict.MISMATCH) {
            boolean yearsDiffer = tagYear > 0 && wantYear > 0 && Math.abs(tagYear - wantYear) >= 2;
            if (r != Verdict.MATCH || yearsDiffer) return "file is titled \"" + containerTitle.trim() + "\"";
        }
        return null;
    }
}
