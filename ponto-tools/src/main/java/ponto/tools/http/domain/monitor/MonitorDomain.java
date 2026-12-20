package ponto.tools.http.domain.monitor;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Pure domain model for HTTP availability monitors. No framework / adapter types. */
public final class MonitorDomain {
    private MonitorDomain() { }

    public enum Health { PENDING, HEALTHY, DEGRADED, DOWN, PAUSED }

    /** Outcome classification of a single execution. */
    public enum Outcome { SUCCESS, DEGRADED, FAILURE }

    /**
     * @param expectedStatuses HTTP statuses considered successful (never empty after validation)
     * @param jsonPath         optional JSON path (e.g. {@code data.status}); null/blank = no validation
     * @param expectedValue    expected scalar value at {@code jsonPath} (string form comparison)
     * @param environmentId    pinned environment, or null to follow the collection's active one
     */
    public record MonitorConfig(
            String id, String name, String requestId, int intervalSeconds, int timeoutSeconds,
            Set<Integer> expectedStatuses, long maxResponseMs, int failureThreshold,
            String jsonPath, String expectedValue, String environmentId, boolean enabled
    ) {
        public MonitorConfig {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Monitor sem id.");
            if (name == null || name.isBlank()) throw new IllegalArgumentException("Nome do monitor é obrigatório.");
            if (requestId == null || requestId.isBlank()) throw new IllegalArgumentException("Selecione uma requisição existente.");
            if (intervalSeconds < 5 || intervalSeconds > 86400)
                throw new IllegalArgumentException("Intervalo deve ser de 5 a 86400 segundos.");
            if (timeoutSeconds < 1 || timeoutSeconds > 300)
                throw new IllegalArgumentException("Timeout deve ser de 1 a 300 segundos.");
            if (expectedStatuses == null || expectedStatuses.isEmpty())
                throw new IllegalArgumentException("Informe pelo menos um status HTTP esperado.");
            if (maxResponseMs < 1 || maxResponseMs > 300_000)
                throw new IllegalArgumentException("Tempo máximo de resposta deve ser de 1 a 300000 ms.");
            if (failureThreshold < 1 || failureThreshold > 20)
                throw new IllegalArgumentException("Falhas consecutivas para indisponível: 1 a 20.");
            expectedStatuses = Set.copyOf(new TreeSet<>(expectedStatuses));
            if (jsonPath != null && jsonPath.isBlank()) jsonPath = null;
            if (jsonPath != null && (expectedValue == null || expectedValue.isBlank()))
                throw new IllegalArgumentException("Validação JSON exige um valor esperado.");
            if (jsonPath == null) expectedValue = null;
        }

        public boolean validatesJson() { return jsonPath != null; }

        public MonitorConfig withEnabled(boolean e) {
            return new MonitorConfig(id, name, requestId, intervalSeconds, timeoutSeconds,
                    expectedStatuses, maxResponseMs, failureThreshold, jsonPath, expectedValue, environmentId, e);
        }
    }

    /** One persisted execution. Never carries headers, bodies or credentials. */
    public record MonitorRun(
            String id, Instant executedAt, int status, long elapsedMs,
            Outcome outcome, String validationDetail, String error
    ) { }

    /** Mutable runtime state persisted next to the config. */
    public record MonitorState(
            Health health, int consecutiveFailures,
            Instant lastRunAt, Instant nextRunAt, Instant lastSuccessAt
    ) {
        public static MonitorState pending() {
            return new MonitorState(Health.PENDING, 0, null, null, null);
        }

        /** Next state after one evaluated outcome (paused/deleted handled by caller). */
        public MonitorState after(Outcome outcome, int failureThreshold, Instant now) {
            return switch (outcome) {
                case SUCCESS -> new MonitorState(Health.HEALTHY, 0, now, null, now);
                case DEGRADED -> new MonitorState(Health.DEGRADED, 0, now, null, lastSuccessAt);
                case FAILURE -> {
                    int cf = consecutiveFailures + 1;
                    yield new MonitorState(cf >= failureThreshold ? Health.DOWN : Health.DEGRADED, cf, now, null, lastSuccessAt);
                }
            };
        }
    }

    public record MonitorSettings(int retentionDays, int maxConcurrency, int tickSeconds) {
        public static final MonitorSettings DEFAULT = new MonitorSettings(7, 4, 1);
        public MonitorSettings {
            if (retentionDays < 1 || retentionDays > 90)
                throw new IllegalArgumentException("Retenção deve ser de 1 a 90 dias.");
            if (maxConcurrency < 1 || maxConcurrency > 16)
                throw new IllegalArgumentException("Concorrência global deve ser de 1 a 16.");
            if (tickSeconds < 1 || tickSeconds > 30)
                throw new IllegalArgumentException("Tick do agendador deve ser de 1 a 30 segundos.");
        }
    }

    /** Aggregates over persisted runs. {@code availability24h} is null when there is no run in the window. */
    public record MonitorStats(
            Double availability24h, Double averageMs, Double p95Ms,
            long runCount, long successCount, long failureCount, long degradedCount,
            List<Incident> incidents
    ) {
        public record Incident(Instant startedAt, Instant endedAt, int failures, String lastError) { }

        public static MonitorStats compute(List<MonitorRun> runs, Instant now) {
            Instant since = now.minusSeconds(24 * 3600L);
            List<MonitorRun> window = runs.stream().filter(r -> !r.executedAt().isBefore(since)).toList();
            Double availability = null;
            if (!window.isEmpty()) {
                long ok = window.stream().filter(r -> r.outcome() == Outcome.SUCCESS).count();
                availability = (double) ok / window.size();
            }
            List<Long> latencies = window.stream().mapToLong(MonitorRun::elapsedMs).sorted().boxed().toList();
            Double avg = latencies.isEmpty() ? null
                    : latencies.stream().mapToLong(Long::longValue).average().orElse(0);
            Double p95 = latencies.isEmpty() ? null
                    : (double) latencies.get((int) Math.ceil(0.95 * latencies.size()) - 1);
            // Incidents: maximal runs of FAILURE outcomes (chronological order expected).
            List<Incident> incidents = new java.util.ArrayList<>();
            Instant start = null, end = null; int count = 0; String lastErr = null;
            for (MonitorRun r : runs) {
                if (r.outcome() == Outcome.FAILURE) {
                    if (start == null) start = r.executedAt();
                    end = r.executedAt(); count++; lastErr = r.error();
                } else if (start != null) {
                    incidents.add(new Incident(start, end, count, lastErr));
                    start = null; count = 0; lastErr = null;
                }
            }
            if (start != null) incidents.add(new Incident(start, end, count, lastErr));
            java.util.Collections.reverse(incidents);
            return new MonitorStats(availability, avg, p95, runs.size(),
                    runs.stream().filter(r -> r.outcome() == Outcome.SUCCESS).count(),
                    runs.stream().filter(r -> r.outcome() == Outcome.FAILURE).count(),
                    runs.stream().filter(r -> r.outcome() == Outcome.DEGRADED).count(), incidents);
        }
    }

    /**
     * Sanitises an error string before persistence/logging: removes credential
     * material (Bearer/Basic tokens, secret assignments) and any literal secret
     * values supplied by the caller. Truncates to a safe length.
     */
    public static String sanitizeError(String error, List<String> secretValues) {
        if (error == null || error.isBlank()) return null;
        String out = error;
        if (secretValues != null) {
            for (String v : secretValues) {
                if (v != null && v.length() >= 4) out = out.replace(v, "********");
            }
        }
        out = out.replaceAll("(?i)(Bearer|Basic)\\s+\\S+", "$1 ********")
                .replaceAll("(?i)((?:password|passwd|pwd|secret|token|api[-_]?key|access[-_]?key)\\s*[:=]\\s*)[^\\s,;\"']+", "$1********")
                .replaceAll("(?i)(Authorization\\s*:\\s*)[^\\r\\n]+", "$1********")
                .replaceAll("(?i)(Cookie\\s*:\\s*)[^\\r\\n]+", "$1********");
        out = out.replaceAll("\\s+", " ").trim();
        return out.length() > 300 ? out.substring(0, 300) : out;
    }
}
