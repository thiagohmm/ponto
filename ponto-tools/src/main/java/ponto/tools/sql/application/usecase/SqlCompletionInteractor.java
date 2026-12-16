package ponto.tools.sql.application.usecase;

import ponto.tools.sql.application.port.in.SqlCompletionQuery;
import ponto.tools.sql.application.port.out.SqlDatabasePort;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Autocomplete for the SQL editor. Metadata is fetched once per connection and cached
 * for {@link #TTL_MS}; each keystroke only re-ranks the cached list, so typing stays fast.
 */
public final class SqlCompletionInteractor implements SqlCompletionQuery {
    static final long TTL_MS = 120_000L;
    static final int DEFAULT_LIMIT = 60;
    static final int MAX_LIMIT = 500;
    /** Ceiling for the metadata snapshot pulled in a single driver call. */
    static final int SNAPSHOT_LIMIT = 3000;

    private final SqlDatabasePort db;
    private final Map<String, Snapshot> cache = new ConcurrentHashMap<>();

    public SqlCompletionInteractor(SqlDatabasePort db) {
        this.db = db;
    }

    private static final class Snapshot {
        final long at;
        final List<Map<String, Object>> objects;
        final Map<String, List<Map<String, Object>>> columns = new ConcurrentHashMap<>();

        Snapshot(long at, List<Map<String, Object>> objects) {
            this.at = at;
            this.objects = objects;
        }
    }

    @Override
    public Map<String, Object> complete(String connectionId, String prefix, String schema, String table, int limit)
            throws Exception {
        String p = prefix == null ? "" : prefix.trim();
        int lim = (limit <= 0 || limit > MAX_LIMIT) ? DEFAULT_LIMIT : limit;

        Snapshot snap = snapshot(connectionId);
        List<Map<String, Object>> tables = rank(snap.objects, o -> String.valueOf(o.get("name")), p, lim);
        if (tables.isEmpty() && !p.isEmpty() && snap.objects.size() >= SNAPSHOT_LIMIT) {
            // Huge catalog: the snapshot may not contain this prefix — ask the driver directly.
            tables = db.searchObjects(connectionId, p, lim);
        }

        List<Map<String, Object>> columns = new ArrayList<>();
        if (table != null && !table.isBlank()) {
            String sc = (schema == null || schema.isBlank()) ? null : schema;
            String key = (sc == null ? "" : sc) + "." + table;
            List<Map<String, Object>> cols = snap.columns.computeIfAbsent(key, k -> {
                try {
                    return db.listColumns(connectionId, sc, table);
                } catch (Exception e) {
                    return List.of();
                }
            });
            columns = rank(cols, c -> String.valueOf(c.get("name")), p, lim);
        }

        return Map.of(
                "tables", tables,
                "columns", columns,
                "prefix", p,
                "cached", true
        );
    }

    @Override
    public void invalidate(String connectionId) {
        cache.remove(connectionId == null ? "" : connectionId);
    }

    private Snapshot snapshot(String connectionId) throws Exception {
        String key = connectionId == null ? "" : connectionId;
        Snapshot s = cache.get(key);
        if (s != null && System.currentTimeMillis() - s.at < TTL_MS) return s;
        List<Map<String, Object>> objects = db.searchObjects(connectionId, "", SNAPSHOT_LIMIT);
        Snapshot fresh = new Snapshot(System.currentTimeMillis(), objects);
        cache.put(key, fresh);
        return fresh;
    }

    /**
     * Keeps names containing {@code prefix} (case-insensitive), prefix-matches first,
     * then alphabetical. Empty prefix keeps everything, ordered alphabetically.
     */
    static <T> List<T> rank(List<T> items, Function<T, String> nameFn, String prefix, int limit) {
        String p = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        List<T> out = new ArrayList<>();
        for (T item : items) {
            String name = nameFn.apply(item);
            if (name == null || name.isBlank() || "null".equals(name)) continue;
            if (p.isEmpty() || name.toLowerCase(Locale.ROOT).contains(p)) out.add(item);
        }
        out.sort(Comparator
                .comparingInt((T t) -> {
                    String name = String.valueOf(nameFn.apply(t)).toLowerCase(Locale.ROOT);
                    if (p.isEmpty()) return 2;
                    if (name.startsWith(p)) return 0;
                    int idx = name.indexOf(p);
                    return idx > 0 ? 1 : 2;
                })
                .thenComparing(t -> String.valueOf(nameFn.apply(t)), String.CASE_INSENSITIVE_ORDER));
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }
}