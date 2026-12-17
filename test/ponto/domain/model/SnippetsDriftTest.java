package ponto.domain.model;

import ponto.domain.model.common.Snippets;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the one place this catalog is duplicated: {@code SNIPPETS} in the local
 * SQL client ({@code web-sql/src/screens/SqlEditorTab.tsx}). The backend serves
 * {@link Snippets#CATALOG} on {@code GET /api/snippets}; if the two lists drift,
 * the overlay and the SQL client start offering different templates — a quiet bug.
 * {@code docs/backend.md} and {@code docs/frontend.md} both point users here.
 */
class SnippetsDriftTest {
    private static final Path EDITOR = Path.of("web-sql/src/screens/SqlEditorTab.tsx");
    private static final Pattern ENTRY = Pattern.compile(
            "\\{\\s*label:\\s*\"([^\"]*)\"\\s*,\\s*sql:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*\\}");

    private static List<Snippets.Snippet> clientSnippets() throws IOException {
        String source = Files.readString(EDITOR, StandardCharsets.UTF_8);
        int start = source.indexOf("const SNIPPETS = [");
        assertTrue(start >= 0, "SNIPPETS literal not found in " + EDITOR);
        int end = source.indexOf("];", start);
        assertTrue(end > start, "SNIPPETS literal is not terminated in " + EDITOR);
        String block = source.substring(start, end);

        List<Snippets.Snippet> out = new ArrayList<>();
        Matcher m = ENTRY.matcher(block);
        while (m.find()) out.add(new Snippets.Snippet(m.group(1), unescape(m.group(2))));
        return out;
    }

    /** The JS string literals in SqlEditorTab.tsx use \n / \" / \\ escapes. */
    private static String unescape(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\' || i + 1 >= raw.length()) { sb.append(c); continue; }
            char next = raw.charAt(++i);
            switch (next) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case '"' -> sb.append('"');
                case '\'' -> sb.append('\'');
                case '\\' -> sb.append('\\');
                default -> sb.append('\\').append(next);
            }
        }
        return sb.toString();
    }

    @Test
    void backendCatalogMatchesTheLocalSqlClient() throws IOException {
        List<Snippets.Snippet> client = clientSnippets();
        assertFalse(client.isEmpty(), "the drift test only means something if it parsed the client list");
        assertEquals(Snippets.CATALOG, client,
                "Snippets.CATALOG (backend) drifted from SNIPPETS in " + EDITOR
                        + " — update both sides together");
    }
}
