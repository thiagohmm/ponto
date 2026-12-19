package ponto.domain.model.alerts;

/**
 * A file whose object-store sync is not settled: {@code kind} ∈ note|card|doc,
 * {@code state} ∈ uploading|failed, {@code parentId} the note/card the file
 * belongs to (the doc's own id), filled by the SQL join in Files#syncFailures.
 */
public record SyncFailure(String kind, int id, int parentId, String name, String state, String error, String crea) { }