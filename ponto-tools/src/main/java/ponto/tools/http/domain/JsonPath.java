package ponto.tools.http.domain;

import java.util.List;
import java.util.Map;

/**
 * Minimal JSON path navigation — port of the browser-side {@code getJsonPath}
 * from http-ui/app.js so server-side evaluation (tests, extractions) uses the
 * same semantics: dot-separated keys, numeric segments index into arrays.
 */
public final class JsonPath {

    private JsonPath() { }

    /** Returns the object at {@code path}, or null when any segment is missing. */
    public static Object get(Object root, String path) {
        if (path == null || path.isEmpty() || path.equals("$")) return root;
        String p = path.startsWith("$.") ? path.substring(2) : path;
        if (p.startsWith("$")) p = p.substring(1);
        Object cur = root;
        for (String rawPart : p.split("\\.")) {
            if (cur == null) return null;
            // optional array index: users[0]
            int lb = rawPart.indexOf('[');
            String key = lb < 0 ? rawPart : rawPart.substring(0, lb);
            if (!key.isEmpty()) {
                if (cur instanceof Map<?, ?> map) {
                    cur = map.get(key);
                } else if (cur instanceof List<?> list && isNumber(key)) {
                    cur = elementAt(list, key);
                } else {
                    return null;
                }
            }
            while (lb >= 0) {
                int rb = rawPart.indexOf(']', lb);
                if (rb < 0) return null;
                String idx = rawPart.substring(lb + 1, rb).trim();
                if (cur instanceof List<?> list) {
                    cur = elementAt(list, idx);
                } else {
                    return null;
                }
                lb = rawPart.indexOf('[', rb);
            }
        }
        return cur;
    }

    private static boolean isNumber(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static Object elementAt(List<?> list, String idx) {
        try {
            int i = Integer.parseInt(idx.trim());
            return (i >= 0 && i < list.size()) ? list.get(i) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** String form of the value at {@code path}, or null. */
    public static String getString(Object root, String path) {
        Object v = get(root, path);
        if (v == null) return null;
        if (v instanceof String s) return s;
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        return null; // objects/arrays have no scalar form here
    }
}