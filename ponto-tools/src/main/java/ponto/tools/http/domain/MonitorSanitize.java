package ponto.tools.http.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanitizes error messages before they reach the monitor history or any log.
 *
 * <p>Exception messages from HTTP stacks can embed the full URL (with tokens
 * in the query string), basic-auth credentials ({@code user:pass@host}) or
 * header values. The history must never contain tokens, passwords or
 * sensitive headers (requirement 14), so this filter:
 * <ul>
 *   <li>strips control characters and collapses whitespace;</li>
 *   <li>masks {@code Bearer …} values;</li>
 *   <li>masks {@code key=value}/{@code key: ***} pairs whose key looks
 *       sensitive (token, secret, password, api key, signature, cookie…);</li>
 *   <li>masks credentials inside URLs ({@code scheme://user:***@host});</li>
 *   <li>truncates to a bounded length.</li>
 * </ul>
 * Structurally, the history never stores headers, bodies or the request URL —
 * this is defense in depth for free-form error text.
 */
public final class MonitorSanitize {
    private MonitorSanitize() { }

    public static final int MAX_LENGTH = 280;

    private static final Pattern BEARER = Pattern.compile("(?i)\\b(bearer\\s+)(\\S+)");
    private static final Pattern URL_CRED =
            Pattern.compile("(?i)\\b(https?://)([^/\\s@:]+:)[^@\\s/]+@");
    private static final Pattern SENSITIVE_KV = Pattern.compile(
            "(?i)\\b(access[-_]?token|refresh[-_]?token|auth[-_]?token|token|secret|password|passwd|pwd"
            + "|api[-_]?key|apikey|access[-_]?key|secret[-_]?key|session[-_]?key|signature|credential"
            + "|x[-_]?amz[-_a-z]*"
            + "|authorization|cookie|set[-_]?cookie)(\"?\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;}&]+)");

    /** Returns a safe, bounded, single-line version of {@code message}, or null. */
    public static String sanitize(String message) {
        if (message == null) return null;
        String s = message.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) return null;
        s = BEARER.matcher(s).replaceAll("$1***");
        s = URL_CRED.matcher(s).replaceAll("$1***:***@");
        s = SENSITIVE_KV.matcher(s).replaceAll("$1$2***");
        if (s.length() > MAX_LENGTH) {
            s = s.substring(0, MAX_LENGTH - 1) + "…";
        }
        return s;
    }

    /** True when the text still contains something that looks like a secret. */
    public static boolean looksSensitive(String message) {
        if (message == null) return false;
        Matcher b = BEARER.matcher(message);
        while (b.find()) {
            String value = b.group(2);
            if (value != null && !value.contains("***")) return true;
        }
        Matcher m = SENSITIVE_KV.matcher(message);
        while (m.find()) {
            String value = m.group(3);
            if (value != null && !value.contains("***")) return true;
        }
        return false;
    }
}
