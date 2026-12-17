package ponto.adapter.in.web;

/**
 * Helpers de texto compartilhados entre as rotas HTTP (package-private).
 */
final class TextUtil {

    private TextUtil() { }

    static String nz(String s) { return s == null ? "" : s; }

    static boolean isBlank(String s) { return s == null || s.isBlank(); }
}
