package ponto.domain.model.common;

import java.util.List;

/**
 * SQL templates shared by the global search overlay and the local SQL client.
 * The web client mirrors this list in {@code web-sql/src/screens/SqlEditorTab.tsx}
 * ({@code SNIPPETS}); keep them identical — see the drift test in the suite.
 */
public final class Snippets {
    private Snippets() { }

    public record Snippet(String label, String sql) { }

    public static final List<Snippet> CATALOG = List.of(
            new Snippet("SELECT básico",
                    "SELECT *\nFROM tabela\nWHERE 1 = 1\nLIMIT 100;"),
            new Snippet("GROUP BY + COUNT",
                    "SELECT coluna, COUNT(*) AS total\nFROM tabela\nGROUP BY coluna\nORDER BY total DESC\nLIMIT 50;"),
            new Snippet("INNER JOIN",
                    "SELECT a.*, b.*\nFROM tabela_a a\nINNER JOIN tabela_b b ON b.a_id = a.id\nLIMIT 100;"),
            new Snippet("CTE (WITH)",
                    "WITH base AS (\n  SELECT *\n  FROM tabela\n)\nSELECT *\nFROM base\nLIMIT 100;"));
}
