package ponto.tools.http.application.port.in;

import ponto.tools.http.domain.DeclarativeTests;

import java.util.List;
import java.util.Map;

/**
 * Server-side collection runner (Fase 3): executes the items of a folder in
 * order, evaluating the declarative tests saved on each item and applying the
 * response extractions into the environment variables of subsequent items.
 */
public interface RunCollectionUseCase {

    record StartCommand(String folderId, String environmentId, long delayMs, boolean stopOnFailure) { }

    record ItemResult(
            String itemId,
            String name,
            int status,
            long elapsedMs,
            String error,
            List<DeclarativeTests.TestResult> tests,
            Map<String, String> extracted,
            String requestSummary
    ) { }

    record RunState(
            boolean running,
            String folderId,
            String folderName,
            int total,
            int index,
            String error,
            List<ItemResult> results
    ) {
        public static RunState idle() {
            return new RunState(false, null, null, 0, 0, null, List.of());
        }
    }

    /** Starts the run asynchronously. Throws IllegalArgumentException if one is already running. */
    void start(StartCommand cmd);

    /** Cancels the run: stops before the next item and aborts the in-flight request. */
    boolean cancel();

    /** Current progress snapshot (safe to read from any thread). */
    RunState state();
}