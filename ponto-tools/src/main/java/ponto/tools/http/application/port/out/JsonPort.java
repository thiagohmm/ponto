package ponto.tools.http.application.port.out;

/** Minimal JSON parsing port — keeps the domain pure of any JSON library. */
@FunctionalInterface
public interface JsonPort {
    /** Parses {@code text} into maps/lists/scalars; implementations return null on failure. */
    Object parse(String text);

    static Object safeParse(JsonPort port, String text) {
        if (port == null || text == null || text.isBlank()) return null;
        try {
            return port.parse(text);
        } catch (Exception e) {
            return null;
        }
    }
}