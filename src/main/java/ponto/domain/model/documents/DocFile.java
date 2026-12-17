package ponto.domain.model.documents;

/** One stored document (pdf, word, excel, image, text…); bytes live in S3, the row is the index. */
public record DocFile(int id, String name, String key, long size, String ctype, String crea) { }