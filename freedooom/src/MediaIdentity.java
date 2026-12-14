package com.freedooom.tv;

import java.util.Locale;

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

    MediaIdentity(String mediaType, String imdbId, String tmdbId, String title, String year,
                  String edition, int season, int episode, String originalLanguage, String requestedLanguage) {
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
        return new MediaIdentity(mediaType, imdbId, tmdbId, title, year, edition, season, episode, canon, requestedLanguage);
    }

    MediaIdentity withIds(String nextImdb, String nextTmdb) {
        String i = !imdbId.isEmpty() ? imdbId : cleanImdb(nextImdb);
        String t = !tmdbId.isEmpty() ? tmdbId : cleanTmdb(nextTmdb);
        if (i.equals(imdbId) && t.equals(tmdbId)) return this;
        return new MediaIdentity(mediaType, i, t, title, year, edition, season, episode, originalLanguage, requestedLanguage);
    }
}
