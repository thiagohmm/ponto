package ponto.tools.sql.application.port.in;

import java.util.List;
import java.util.Map;

/**
 * Editor autocomplete: tables/views and columns matching what the user typed,
 * resolved from the connection metadata (with an in-memory cache).
 */
public interface SqlCompletionQuery {
    /**
     * @param connectionId target connection
     * @param prefix       text typed right before the caret (may be empty)
     * @param schema       optional schema qualifier of {@code table}
     * @param table        optional table; when present its columns are also suggested
     * @param limit        max items per category (clamped)
     * @return {@code { tables: [...], columns: [...] }}
     */
    Map<String, Object> complete(String connectionId, String prefix, String schema, String table, int limit) throws Exception;

    /** Drops cached metadata for a connection (after edits, reconnects, DDL). */
    void invalidate(String connectionId);
}