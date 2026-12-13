package com.couchweb.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class BookmarkStore {
    private static final String PREFS = "couchweb_prefs";
    private static final String KEY_BOOKMARKS = "bookmarks_v1";
    private static final String KEY_HISTORY = "history_v1";
    private static final int MAX_HISTORY = 20;

    private final SharedPreferences prefs;

    public BookmarkStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.contains(KEY_BOOKMARKS)) {
            seedDefaults();
        }
    }

    private void seedDefaults() {
        try {
            JSONArray arr = new JSONArray();
            arr.put(makeItem("Catflix", "https://catflix.su"));
            arr.put(makeItem("YouTube", "https://www.youtube.com"));
            arr.put(makeItem("Google", "https://www.google.com"));
            arr.put(makeItem("Twitch", "https://www.twitch.tv"));
            prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private JSONObject makeItem(String name, String url) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", String.valueOf(System.nanoTime()) + "_" + Math.abs(url.hashCode()));
        o.put("name", name);
        o.put("url", url);
        return o;
    }

    public synchronized JSONArray getBookmarks() {
        try {
            return new JSONArray(prefs.getString(KEY_BOOKMARKS, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public synchronized void addBookmark(String name, String rawUrl) {
        String url = normalizeUrl(rawUrl);
        if (url.isEmpty()) return;
        String cleanName = (name == null || name.trim().isEmpty()) ? deriveName(url) : name.trim();
        try {
            JSONArray arr = getBookmarks();
            // Avoid duplicates by URL; update name if exists
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                if (url.equalsIgnoreCase(item.optString("url"))) {
                    item.put("name", cleanName);
                    prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply();
                    return;
                }
            }
            arr.put(makeItem(cleanName, url));
            prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public synchronized void deleteBookmark(String idOrUrl) {
        if (idOrUrl == null) return;
        try {
            JSONArray arr = getBookmarks();
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                if (!idOrUrl.equals(item.optString("id")) && !idOrUrl.equals(item.optString("url"))) {
                    next.put(item);
                }
            }
            prefs.edit().putString(KEY_BOOKMARKS, next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public synchronized JSONArray getHistory() {
        try {
            return new JSONArray(prefs.getString(KEY_HISTORY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public synchronized void recordHistory(String title, String url) {
        if (url == null || !url.startsWith("http")) return;
        try {
            JSONArray current = getHistory();
            List<JSONObject> list = new ArrayList<>();
            JSONObject entry = new JSONObject();
            entry.put("title", (title == null || title.trim().isEmpty()) ? deriveName(url) : title.trim());
            entry.put("url", url);
            list.add(entry);
            for (int i = 0; i < current.length() && list.size() < MAX_HISTORY; i++) {
                JSONObject old = current.getJSONObject(i);
                if (!url.equalsIgnoreCase(old.optString("url"))) {
                    list.add(old);
                }
            }
            JSONArray out = new JSONArray();
            for (JSONObject o : list) out.put(o);
            prefs.edit().putString(KEY_HISTORY, out.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static String normalizeUrl(String input) {
        if (input == null) return "";
        String s = input.trim();
        if (s.isEmpty()) return "";
        if (s.startsWith("http://") || s.startsWith("https://")) return s;
        // If it contains spaces or no dot, treat as a Google search
        if (s.contains(" ") || !s.contains(".")) {
            return "https://www.google.com/search?q=" + android.net.Uri.encode(s);
        }
        return "https://" + s;
    }

    public static String deriveName(String url) {
        try {
            String host = android.net.Uri.parse(url).getHost();
            if (host == null) return url;
            if (host.startsWith("www.")) host = host.substring(4);
            int dot = host.indexOf('.');
            String base = dot > 0 ? host.substring(0, dot) : host;
            if (base.isEmpty()) return host;
            return Character.toUpperCase(base.charAt(0)) + base.substring(1);
        } catch (Exception e) {
            return url;
        }
    }
}
