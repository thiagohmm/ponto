package ponto.domain.model;

/** A label for documents; independent from note tags. */
public record DocTag(int id, String name, String color, String crea) { }