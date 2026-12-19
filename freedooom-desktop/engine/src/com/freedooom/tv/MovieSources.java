package com.freedooom.tv;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

final class MovieSources {
    static final String HOME = "https://movies.freedooom.invalid/";
    private static final class Site {
        final String base, page, watch;
        Site(String host,String page,String watch){
            base="https://"+host;
            this.page=page;
            this.watch=watch;
        }
        String url(String route,String id,String slug){
            return base+route.replace("{id}",id).replace("{slug}",slug);
        }
    }
    private static final Map<String,Site> sites = new LinkedHashMap<>();
    static {
        String movie="/movie/{id}", pstream="/media/tmdb-movie-{id}-{slug}", shortPath="/m/{slug}-{id}";
        sites.put("ArrowTV",new Site("arrowtv.net",movie,"/watch"+movie));
        sites.put("Cinezo",new Site("www.cinezo.st",movie,"/watch"+movie));
        sites.put("7Movies",new Site("7movies.mn",movie,movie+"/watch"));
        sites.put("Catflix",new Site("catflix.mov",pstream,pstream));
        sites.put("Sleepy",new Site("sleepy.lat",shortPath,shortPath));
        sites.put("Watched",new Site("watched.cx",movie,movie));
        sites.put("Basement",new Site("basement.rest",pstream,pstream));
        sites.put("Sinya",new Site("sinya.st",shortPath,shortPath+"?w=1"));
        sites.put("7Shows",new Site("7shows.st",movie,movie+"/watch"));
        sites.put("SnugTV",new Site("snugtv.one",movie,"/watch"+movie));
        sites.put("Bingr",new Site("bingr.st",movie,"/watch"+movie));
        sites.put("ArrowTV 2",new Site("arrowtv.st",movie,"/watch"+movie));
        sites.put("CinemaOS 4",new Site("cinemaos.in",movie,"/watch"+movie));
        sites.put("GreyBox",new Site("www.greyboxtv.stream",movie,"/movie/watch/{id}"));
        sites.put("4Movie",new Site("4movie.in",movie,movie));
        sites.put("LE MOVIE",new Site("lemovie.site",movie,movie));
        sites.put("TaroFlix",new Site("taroflix.net","/watch/{id}?media_type=movie","/watch/{id}?media_type=movie"));
        sites.put("Cno",new Site("cno.to",movie+"-{slug}","/watch/{id}-{slug}"));
        sites.put("Cno Beta",new Site("beta.cno.to",movie+"-{slug}","/watch/{id}-{slug}"));
        String anime="/watch/movie/{id}-{slug}";
        sites.put("AniCine",new Site("anicine.live",anime,anime));
        sites.put("Meowly",new Site("meowly.qzz.io","/watch"+movie,"/watch"+movie));
    }
    static boolean allowed(String url) {
        for (Site site : sites.values()) if (url.startsWith(site.base + "/")) return true;
        return false;
    }
    static String adapter(String url){
        for(Map.Entry<String,Site> entry:sites.entrySet())
            if((url+"/").startsWith(entry.getValue().base+"/"))return entry.getKey();
        return "";
    }
    static List<String> directory() {
        return new ArrayList<>(sites.keySet());
    }

    static List<String> rank(String html) {
        List<String> result = new ArrayList<>();
        Matcher links = Pattern.compile("href=\"(https://[^/\"]+)(?:/[^\"]*)?\"").matcher(html);
        while (links.find()) {
            for (String name : sites.keySet())
                if (sites.get(name).base.equals(links.group(1)) && !result.contains(name)) result.add(name);
        }
        for (String name : sites.keySet()) if (!result.contains(name)) result.add(name);
        return result;
    }

    static String watchUrl(String site, String id, String title) {
        Site provider = sites.get(site);
        if (provider == null || id == null || !id.matches("[1-9][0-9]{0,9}") ||
                title == null || title.length() > 300 || normalize(title).isEmpty()) return "";
        String slug = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","-").replaceAll("^-|-$","");
        return provider.url(provider.watch,id,slug);
    }

    // Optional live adapter smoke test only. Playback never waits for a title check.
    static String match(String site, String id, String title) throws IOException {
        String url=watchUrl(site,id,title);
        if(url.isEmpty())return "";
        Site provider=sites.get(site);
        String slug=title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+","-").replaceAll("^-|-$","");
        return matches(read(provider.url(provider.page,id,slug),true),title)?url:"";
    }

    static boolean matches(String html, String title) {
        Matcher tag = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        String key = normalize(title);
        return !key.isEmpty() && tag.find() && (" " + normalize(tag.group(1)) + " ").contains(" " + key + " ");
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("&(#\\d+|\\w+);"," ")
                .replaceAll("[^\\p{L}\\p{N}]+"," ").trim();
    }

    static String releases(String language, String year) throws IOException {
        if (language == null || year == null || !year.matches("20[0-9]{2}")) return "";
        switch (language) {
            case "English": language = "American"; break;
            case "Korean": language = "South_Korean"; break;
            case "Telugu": case "Hindi": case "Tamil": case "Malayalam":
            case "Kannada": case "Marathi": case "Punjabi": case "Bengali":
            case "Japanese": case "Spanish": case "French": break;
            default: return "";
        }
        return read("https://en.wikipedia.org/wiki/List_of_" + language + "_films_of_" + year);
    }

    static String catalog(String path) throws IOException {
        return read("https://94c8cb9f702d-tmdb-addon.baby-beamup.club/catalog/movie/" + path);
    }

    /** Resolves trusted original language from TVMaze (series) or Wikidata P345->P364 (movies/fallback); never guesses. */
    static String originalLanguage(String mediaType, String imdbId) {
        String clean = MediaIdentity.cleanImdb(imdbId);
        if (clean.isEmpty()) return "";
        if ("series".equalsIgnoreCase(mediaType)) {
            try {
                String json = StreamBackend.httpGet("https://api.tvmaze.com/lookup/shows?imdb=" + clean,
                    null, 2500, 3000, 65536);
                String lang = parseTvMazeLanguage(json);
                if (!lang.isEmpty()) return lang;
            } catch (IOException ignored) {}
        }
        try {
            String query = "SELECT ?langLabel WHERE { ?item wdt:P345 \"" + clean
                + "\"; wdt:P364 ?lang. SERVICE wikibase:label { bd:serviceParam wikibase:language \"en\". } } LIMIT 3";
            String url = "https://query.wikidata.org/sparql?format=json&query="
                + URLEncoder.encode(query, StandardCharsets.UTF_8.name());
            Map<String, String> h = Collections.singletonMap("Accept", "application/sparql-results+json");
            String json = StreamBackend.httpGet(url, h, 2500, 3500, 32768);
            return parseWikidataLanguage(json);
        } catch (IOException ignored) {
            return "";
        }
    }

    static String parseTvMazeLanguage(String json) {
        Map<String, Object> obj = MiniJson.asObject(MiniJson.parse(json));
        if (obj == null) return "";
        String canon = StreamSniffer.canonicalLanguage(MiniJson.str(obj, "language"));
        return canon != null ? canon : "";
    }

    static String parseWikidataLanguage(String json) {
        Map<String, Object> root = MiniJson.asObject(MiniJson.parse(json));
        Map<String, Object> results = root != null ? MiniJson.asObject(root.get("results")) : null;
        List<Object> bindings = results != null ? MiniJson.asArray(results.get("bindings")) : null;
        if (bindings == null) return "";
        for (Object item : bindings) {
            Map<String, Object> row = MiniJson.asObject(item);
            Map<String, Object> lbl = row != null ? MiniJson.asObject(row.get("langLabel")) : null;
            String val = MiniJson.str(lbl, "value");
            String canon = StreamSniffer.canonicalLanguage(val);
            if (canon != null) return canon;
        }
        return "";
    }

    private static String read(String url) throws IOException {
        return read(url,false);
    }
    private static String read(String url,boolean titleOnly) throws IOException {
        HttpURLConnection c = (HttpURLConnection)new URL(url).openConnection();
        if (url.startsWith("https://en.wikipedia.org/")) {
            c.setRequestProperty("User-Agent", "Freedooom/2.0.9 (Desktop movie library; https://github.com/lagoonitself/couchweb)");
        }
        c.setConnectTimeout(3500);
        c.setReadTimeout(url.contains("baby-beamup.club") ? 13500 : 4500);
        c.setInstanceFollowRedirects(false);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP "+c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                int limit = titleOnly?524288:url.startsWith("https://en.wikipedia.org/") ? 4000000 : 1500000;
                String tail="";
                while (out.size() < limit && (n = in.read(buf)) > 0) {
                    out.write(buf,0,n);
                    if(titleOnly){
                        String chunk=tail+new String(buf,0,n,StandardCharsets.ISO_8859_1);
                        if(chunk.toLowerCase(Locale.ROOT).contains("</title>"))break;
                        tail=chunk.substring(Math.max(0,chunk.length()-7));
                    }
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { c.disconnect(); }
    }
}
