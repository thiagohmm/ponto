package ponto.application.port.out;

import java.util.List;

/** Outbound port for generating text embeddings for semantic note search. */
public interface EmbeddingPort {
    boolean enabled();
    String model();
    List<Float> embedOne(String text);
}
