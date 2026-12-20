package ponto.tools.http.adapter.out.http;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reproduz o bug de cancelamento: {@code cancel()} antes do socket ser registrado
 * é um no-op — a requisição nunca é abortada e fica órfã (thread + conexão).
 */
class HttpExecutorCancelTest {

    @Test
    void cancelBeforeSocketRegistrationIsRecorded() {
        HttpExecutor executor = new HttpExecutor();
        // Nenhum socket foi registrado ainda (requisição ainda não iniciou).
        assertTrue(executor.cancel("rid-early"),
                "cancel() deve retornar true mesmo sem socket registrado (a cancelamento é registrada)");
    }

    @Test
    void requestStartedWithCancelledIdAbortsBeforeNetworkIo() {
        HttpExecutor executor = new HttpExecutor();
        executor.cancel("rid-abort");
        // URL local que nunca deve ser contactada (cancelamento antes de qualquer I/O).
        var result = executor.send(new HttpExecutor.Request(
                "GET", "http://127.0.0.1:1/never", List.of(), null, false, 5,
                HttpExecutor.DEFAULT_MAX_BYTES, null, null, null, "rid-abort", null, null, null, null));
        assertEquals("Requisição cancelada.", result.error(),
                "requisição cancelada deve abortar antes de qualquer I/O de rede");
    }
}
