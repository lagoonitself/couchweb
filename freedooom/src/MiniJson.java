package com.freedooom.tv;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal RFC 8259 JSON parser with zero Android dependencies so backend parsers run in plain JDK tests. */
final class MiniJson {
    private final String s;
    private int pos;

    private MiniJson(String s) {
        this.s = s != null ? s : "";
    }

    static Object parse(String text) {
        if (text == null || text.isEmpty()) return null;
        MiniJson p = new MiniJson(text);
        p.skipWs();
        if (p.pos >= p.s.length()) return null;
        return p.readValue();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asObject(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> asArray(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    static String str(Map<String, Object> obj, String key) {
        if (obj == null) return "";
        Object v = obj.get(key);
        return v instanceof String ? (String) v : (v != null ? String.valueOf(v) : "");
    }

    static boolean bool(Map<String, Object> obj, String key, boolean def) {
        if (obj == null) return def;
        Object v = obj.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return Boolean.parseBoolean((String) v);
        return def;
    }

    static int numInt(Map<String, Object> obj, String key, int def) {
        if (obj == null) return def;
        Object v = obj.get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try { return Integer.parseInt((String) v); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    static long numLong(Map<String, Object> obj, String key, long def) {
        if (obj == null) return def;
        Object v = obj.get(key);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try { return Long.parseLong((String) v); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    private void skipWs() {
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
            else break;
        }
    }

    private Object readValue() {
        skipWs();
        if (pos >= s.length()) return null;
        char c = s.charAt(pos);
        if (c == '{') return readObject();
        if (c == '[') return readArray();
        if (c == '"') return readString();
        if (c == 't' && s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
        if (c == 'f' && s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
        if (c == 'n' && s.startsWith("null", pos)) { pos += 4; return null; }
        if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
        throw new IllegalArgumentException("Unexpected JSON char at " + pos + ": " + c);
    }

    private Map<String, Object> readObject() {
        Map<String, Object> map = new LinkedHashMap<>();
        pos++; // '{'
        skipWs();
        if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
        while (pos < s.length()) {
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != '"') break;
            String key = readString();
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != ':') break;
            pos++;
            map.put(key, readValue());
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; break; }
            break;
        }
        return map;
    }

    private List<Object> readArray() {
        List<Object> list = new ArrayList<>();
        pos++; // '['
        skipWs();
        if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
        while (pos < s.length()) {
            list.add(readValue());
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; break; }
            break;
        }
        return list;
    }

    private String readString() {
        pos++; // '"'
        StringBuilder sb = new StringBuilder();
        while (pos < s.length()) {
            char c = s.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c == '\\' && pos < s.length()) {
                char e = s.charAt(pos++);
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 <= s.length()) {
                            String hex = s.substring(pos, pos + 4);
                            try { sb.append((char) Integer.parseInt(hex, 16)); } catch (NumberFormatException ignored) {}
                            pos += 4;
                        }
                        break;
                    default: sb.append(e); break;
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private Number readNumber() {
        int start = pos;
        if (s.charAt(pos) == '-') pos++;
        while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
        boolean flt = false;
        if (pos < s.length() && s.charAt(pos) == '.') {
            flt = true;
            pos++;
            while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
        }
        if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
            flt = true;
            pos++;
            if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
            while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
        }
        String raw = s.substring(start, pos);
        try {
            if (flt) return Double.parseDouble(raw);
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
