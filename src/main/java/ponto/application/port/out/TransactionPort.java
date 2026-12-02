package ponto.application.port.out;

import java.util.function.Supplier;

/** Outbound port for transactional execution boundaries. */
public interface TransactionPort {
    <T> T execute(Supplier<T> work);
    void executeVoid(Runnable work);
}
