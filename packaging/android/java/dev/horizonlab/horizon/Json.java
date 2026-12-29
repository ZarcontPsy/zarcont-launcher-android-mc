package dev.horizonlab.horizon;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Small JSON reader/writer for the content hub. Hand-written so the APK needs no extra library
 * (smaller APK, faster start, no reflection).
 */
final class Json {
    private Json() {}

    static Object parse(String text) {
        Parser p = new Parser(text);
        Object v = p.value();
        p.ws();
        if (p.i != p.s.length()) throw new IllegalArgumentException("JSON: trailing characters at " + p.i);
        return v;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> arr(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    static Map<String, Object> map(Object o, String key) {
        Map<String, Object> m = obj(o);
        return m == null ? null : obj(m.get(key));
    }

    static List<Object> list(Object o, String key) {
        Map<String, Object> m = obj(o);
        return m == null ? null : arr(m.get(key));
    }

    static String str(Object o, String key) {
        Map<String, Object> m = obj(o);
        if (m == null) return null;
        Object v = m.get(key);
        return v instanceof String ? (String) v : null;
    }

    static String str(Object o, String key, String def) {
        String s = str(o, key);
        return s == null ? def : s;
    }

    static long num(Object o, String key, long def) {
        Map<String, Object> m = obj(o);
        if (m == null) return def;
        Object v = m.get(key);
        return v instanceof Number ? ((Number) v).longValue() : def;
    }

    static boolean bool(Object o, String key, boolean def) {
        Map<String, Object> m = obj(o);
        if (m == null) return def;
        Object v = m.get(key);
        return v instanceof Boolean ? (Boolean) v : def;
    }

    static List<String> strings(Object o, String key) {
        List<String> out = new ArrayList<>();
        List<Object> a = list(o, key);
        if (a != null) for (Object v : a) if (v instanceof String) out.add((String) v);
        return out;
    }

    static String quote(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder(s.length() + 2);
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
        return b.toString();
    }

    private static final class Parser {
        final String s;
        int i;
        int depth;

        Parser(String s) {
            this.s = s;
        }

        IllegalArgumentException err(String what) {
            return new IllegalArgumentException("JSON: " + what + " at " + i);
        }

        void ws() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
                else break;
            }
        }

        Object value() {
            ws();
            if (i >= s.length()) throw err("unexpected end");
            char c = s.charAt(i);
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': literal("true"); return Boolean.TRUE;
                case 'f': literal("false"); return Boolean.FALSE;
                case 'n': literal("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return number();
                    throw err("unexpected '" + c + "'");
            }
        }

        void literal(String word) {
            if (!s.startsWith(word, i)) throw err("expected " + word);
            i += word.length();
        }

        Map<String, Object> object() {
            if (++depth > 200) throw err("too deep");
            i++;
            LinkedHashMap<String, Object> m = new LinkedHashMap<>();
            ws();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                depth--;
                return m;
            }
            while (true) {
                ws();
                if (i >= s.length() || s.charAt(i) != '"') throw err("expected key");
                String k = string();
                ws();
                if (i >= s.length() || s.charAt(i) != ':') throw err("expected ':'");
                i++;
                m.put(k, value());
                ws();
                if (i >= s.length()) throw err("unterminated object");
                char c = s.charAt(i++);
                if (c == '}') break;
                if (c != ',') throw err("expected ',' or '}'");
            }
            depth--;
            return m;
        }

        List<Object> array() {
            if (++depth > 200) throw err("too deep");
            i++;
            ArrayList<Object> a = new ArrayList<>();
            ws();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                depth--;
                return a;
            }
            while (true) {
                a.add(value());
                ws();
                if (i >= s.length()) throw err("unterminated array");
                char c = s.charAt(i++);
                if (c == ']') break;
                if (c != ',') throw err("expected ',' or ']'");
            }
            depth--;
            return a;
        }

        String string() {
            i++;
            int start = i;
            // Fast path: no escapes.
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '"') {
                    String out = s.substring(start, i);
                    i++;
                    return out;
                }
                if (c == '\\' || c < 0x20) break;
                i++;
            }
            StringBuilder b = new StringBuilder();
            b.append(s, start, i);
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c != '\\') {
                    b.append(c);
                    continue;
                }
                if (i >= s.length()) throw err("bad escape");
                char e = s.charAt(i++);
                switch (e) {
                    case '"': b.append('"'); break;
                    case '\\': b.append('\\'); break;
                    case '/': b.append('/'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw err("bad \\u escape");
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: throw err("bad escape");
                }
            }
            throw err("unterminated string");
        }

        Object number() {
            int start = i;
            boolean frac = false;
            if (s.charAt(i) == '-') i++;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c >= '0' && c <= '9') i++;
                else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    frac = frac || c == '.' || c == 'e' || c == 'E';
                    i++;
                } else break;
            }
            String t = s.substring(start, i);
            try {
                if (!frac) return Long.valueOf(Long.parseLong(t));
                return Double.valueOf(Double.parseDouble(t));
            } catch (NumberFormatException e) {
                throw err("bad number");
            }
        }
    }
}
