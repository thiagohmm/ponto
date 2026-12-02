package ponto.domain.exception;

/** A resource is absent from the selected company. */
public final class NotFound extends Problema {
    public NotFound(String message) { super(message); }
}
