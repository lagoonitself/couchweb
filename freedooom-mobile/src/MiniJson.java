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
        try {
            Object value = p.readValue();
            p.skipWs();
            if (p.pos != p.s.length()) return null;
            return value;
        } catch (IllegalArgumentException e) {
            return null;
        }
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

    static double numDouble(Map<String, Object> obj, String key, double def) {
        if (obj == null) return def;
        Object v = obj.get(key);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            String s = ((String) v).trim();
            if (!s.isEmpty()) {
                try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
            }
        }
        return def;
    }

    static String stringify(Object value) {
        int cap = 256;
        if (value instanceof Map<?, ?>) cap = Math.max(256, ((Map<?, ?>) value).size() * 64);
        else if (value instanceof List<?>) cap = Math.max(256, ((List<?>) value).size() * 96);
        StringBuilder sb = new StringBuilder(Math.min(cap, 65536));
        writeJson(sb, value);
        return sb.toString();
    }

    private static void writeJson(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String) {
            writeEscaped(sb, (String) value);
        } else if (value instanceof Integer) {
            sb.append(((Integer) value).intValue());
        } else if (value instanceof Long) {
            sb.append(((Long) value).longValue());
        } else if (value instanceof Boolean) {
            sb.append(((Boolean) value).booleanValue() ? "true" : "false");
        } else if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) sb.append('0');
            else sb.append(d);
        } else if (value instanceof Map<?, ?>) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                Object k = e.getKey();
                if (k == null) continue;
                if (!first) sb.append(',');
                first = false;
                writeEscaped(sb, k instanceof String ? (String) k : String.valueOf(k));
                sb.append(':');
                writeJson(sb, e.getValue());
            }
            sb.append('}');
        } else if (value instanceof List<?>) {
            List<?> list = (List<?>) value;
            sb.append('[');
            for (int i = 0, n = list.size(); i < n; i++) {
                if (i > 0) sb.append(',');
                writeJson(sb, list.get(i));
            }
            sb.append(']');
        } else if (value instanceof Iterable<?>) {
            sb.append('[');
            boolean first = true;
            for (Object item : (Iterable<?>) value) {
                if (!first) sb.append(',');
                first = false;
                writeJson(sb, item);
            }
            sb.append(']');
        } else {
            writeEscaped(sb, String.valueOf(value));
        }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static void writeEscaped(StringBuilder sb, String text) {
        sb.append('"');
        int len = text.length();
        int runStart = 0;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x20 && c != '"' && c != '\\') continue;
            if (i > runStart) sb.append(text, runStart, i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    sb.append("\\u00");
                    sb.append(HEX[(c >>> 4) & 0xF]);
                    sb.append(HEX[c & 0xF]);
                    break;
            }
            runStart = i + 1;
        }
        if (runStart < len) sb.append(text, runStart, len);
        sb.append('"');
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
            if (pos >= s.length() || s.charAt(pos) != '"') {
                throw new IllegalArgumentException("Expected object key at " + pos);
            }
            String key = readString();
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != ':') {
                throw new IllegalArgumentException("Expected ':' at " + pos);
            }
            pos++;
            map.put(key, readValue());
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
            throw new IllegalArgumentException("Unterminated object at " + pos);
        }
        throw new IllegalArgumentException("Unterminated object at EOF");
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
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
            throw new IllegalArgumentException("Unterminated array at " + pos);
        }
        throw new IllegalArgumentException("Unterminated array at EOF");
    }

    private String readString() {
        pos++; // '"'
        String src = s;
        int len = src.length();
        int start = pos;
        // Fast path: 99%+ of JSON strings have no escape characters — avoid StringBuilder allocation completely.
        while (pos < len) {
            char c = src.charAt(pos);
            if (c == '"') {
                String out = src.substring(start, pos);
                pos++;
                return out;
            }
            if (c == '\\') break;
            pos++;
        }
        if (pos >= len) throw new IllegalArgumentException("Unterminated string at EOF");
        StringBuilder sb = new StringBuilder(Math.max(16, (pos - start) + 16));
        if (pos > start) sb.append(src, start, pos);
        int runStart = pos;
        while (pos < len) {
            char c = src.charAt(pos++);
            if (c == '"') {
                if (pos - 1 > runStart) sb.append(src, runStart, pos - 1);
                return sb.toString();
            }
            if (c == '\\') {
                if (pos - 1 > runStart) sb.append(src, runStart, pos - 1);
                if (pos >= len) throw new IllegalArgumentException("Unterminated escape at EOF");
                char e = src.charAt(pos++);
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
                        if (pos + 4 <= len) {
                            int code = 0;
                            boolean ok = true;
                            for (int j = 0; j < 4; j++) {
                                int d = Character.digit(src.charAt(pos + j), 16);
                                if (d < 0) { ok = false; break; }
                                code = (code << 4) | d;
                            }
                            if (ok) sb.append((char) code);
                            pos += 4;
                        } else {
                            throw new IllegalArgumentException("Truncated unicode escape at " + pos);
                        }
                        break;
                    default: sb.append(e); break;
                }
                runStart = pos;
            }
        }
        throw new IllegalArgumentException("Unterminated string at EOF");
    }

    private Number readNumber() {
        String src = s;
        int len = src.length();
        int start = pos;
        boolean neg = false;
        if (src.charAt(pos) == '-') { neg = true; pos++; }
        int digStart = pos;
        long acc = 0L;
        while (pos < len) {
            char c = src.charAt(pos);
            if (c < '0' || c > '9') break;
            acc = acc * 10L + (c - '0');
            pos++;
        }
        int digits = pos - digStart;
        boolean flt = false;
        if (pos < len && src.charAt(pos) == '.') {
            flt = true;
            pos++;
            while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
        }
        if (pos < len && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            flt = true;
            pos++;
            if (pos < len && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') pos++;
        }
        if (!flt && digits > 0 && digits <= 18) {
            return Long.valueOf(neg ? -acc : acc);
        }
        String raw = src.substring(start, pos);
        try {
            if (flt) return Double.parseDouble(raw);
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            try {
                return Double.parseDouble(raw);
            } catch (NumberFormatException e2) {
                throw new IllegalArgumentException("Invalid JSON number: " + raw);
            }
        }
    }
}
