package ponto.domain.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.adapter.out.persistence.Db;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HttpClientStoreTest {

    @TempDir
    Path dir;

    @Test
    void saveAndLoadPerCompany() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int companyId = root.listCompanies().execute().get(0).id();
            PontoApplication svc = root.forCompany(companyId);

            Map<String, Object> empty = svc.getHttpClientCollection().execute();
            assertEquals(0L, ((Number) empty.get("revision")).longValue());

            String blob = "{\"name\":\"API\",\"activeId\":\"r1\",\"items\":[{\"id\":\"r1\",\"method\":\"GET\",\"url\":\"https://x.test\"}]}";
            Map<String, Object> saved = svc.saveHttpClientCollection().execute(blob);
            assertTrue(((Number) saved.get("revision")).longValue() > 0);
            assertEquals("API", saved.get("name"));

            Map<String, Object> loaded = svc.getHttpClientCollection().execute();
            assertEquals("API", loaded.get("name"));
            assertEquals(saved.get("revision"), loaded.get("revision"));
        }
    }
}
