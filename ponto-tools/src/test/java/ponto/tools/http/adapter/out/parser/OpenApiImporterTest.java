package ponto.tools.http.adapter.out.parser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiImporterTest {

    private static final String YAML_SPEC = """
            openapi: "3.0.3"
            info:
              title: Test API
              version: 1.0.0
            servers:
              - url: https://api.example.com
            paths:
              /users/{id}:
                parameters:
                  - in: path
                    name: id
                    required: true
                    schema:
                      type: integer
                get:
                  operationId: getUser
                  summary: Get user
                  parameters:
                    - in: header
                      name: X-Trace-Id
                      schema:
                        type: string
                  responses:
                    '200':
                      description: ok
              /users:
                post:
                  summary: Create user
                  requestBody:
                    content:
                      application/json:
                        schema:
                          type: object
                          example:
                            name: Joao
                  responses:
                    '201':
                      description: created
            """;

    @Test
    void importsYamlSpec() {
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(YAML_SPEC), null);
        assertEquals(2, result.drafts().size());
        assertEquals("3.0.3", result.meta().get("specVersion"));
        assertEquals("https://api.example.com", result.meta().get("baseUrl"));
    }

    @Test
    void convertsPathTemplateToVariable() {
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(YAML_SPEC), null);
        List<OpenApiImporter.Draft> drafts = result.drafts();
        OpenApiImporter.Draft getUser = drafts.stream().filter(d -> "GET".equals(d.method())).findFirst().orElseThrow();
        assertTrue(getUser.url().contains("{{id}}"), "path param should become a variable: " + getUser.url());
        assertTrue(getUser.url().startsWith("https://api.example.com"));
    }

    @Test
    void includesHeaderParameters() {
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(YAML_SPEC), null);
        OpenApiImporter.Draft getUser = result.drafts().stream().filter(d -> "GET".equals(d.method())).findFirst().orElseThrow();
        boolean hasTrace = getUser.headers().stream().anyMatch(h -> "X-Trace-Id".equals(h.get("name")));
        assertTrue(hasTrace, "header param should become a header");
    }

    @Test
    void includesRequestBody() {
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(YAML_SPEC), null);
        OpenApiImporter.Draft createUser = result.drafts().stream().filter(d -> "POST".equals(d.method())).findFirst().orElseThrow();
        assertFalse(createUser.body().isBlank(), "POST should carry a JSON body");
        boolean hasContentType = createUser.headers().stream().anyMatch(h -> "Content-Type".equalsIgnoreCase(String.valueOf(h.get("name"))));
        assertTrue(hasContentType);
    }

    @Test
    void rejectsSwagger2() {
        String swagger2 = """
                swagger: "2.0"
                info:
                  title: Old
                  version: 1.0.0
                host: api.example.com
                basePath: /v1
                paths: {}
                """;
        OpenApiImporter imp = new OpenApiImporter();
        var e = assertThrows(IllegalArgumentException.class,
                () -> imp.importFrom(imp.parseForTest(swagger2), null));
        assertTrue(e.getMessage().contains("Swagger 2.0"), "should reject Swagger 2.0 clearly: " + e.getMessage());
    }

    @Test
    void rejectsMissingOpenapiField() {
        OpenApiImporter imp = new OpenApiImporter();
        var e = assertThrows(IllegalArgumentException.class,
                () -> imp.importFrom(imp.parseForTest("{ \"info\": { \"title\": \"X\" } }"), null));
        assertTrue(e.getMessage().contains("openapi"));
    }

    @Test
    void importsJsonSpec() {
        String jsonSpec = """
                {
                  "openapi": "3.1.0",
                  "info": { "title": "JSON API", "version": "1" },
                  "servers": [ { "url": "https://api.example.com/v2" } ],
                  "paths": {
                    "/items": {
                      "get": {
                        "operationId": "listItems",
                        "responses": { "200": { "description": "ok" } }
                      }
                    }
                  }
                }
                """;
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(jsonSpec), null);
        assertEquals(1, result.drafts().size());
        assertEquals("GET", result.drafts().get(0).method());
        assertEquals("https://api.example.com/v2/items", result.drafts().get(0).url());
    }

    @Test
    void resolvesRefsInParametersAndSecurity() {
        String refSpec = """
                openapi: "3.0.3"
                info:
                  title: Refs
                  version: 1
                servers:
                  - url: https://api.example.com
                components:
                  securitySchemes:
                    bearerAuth:
                      type: http
                      scheme: bearer
                  schemas:
                    User:
                      type: object
                paths:
                  /users:
                    get:
                      operationId: listUsers
                      parameters:
                        - $ref: '#/components/schemas/User'
                      security:
                        - bearerAuth: []
                      responses:
                        '200':
                          description: ok
                """;
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(refSpec), null);
        assertEquals(1, result.drafts().size());
        assertEquals("bearer", result.drafts().get(0).authType(), "security scheme should map to bearer");
    }

    @Test
    void mapsApiKeySchemeToApiKeyAuth() {
        String apiKeySpec = """
                openapi: "3.0.3"
                info:
                  title: Key
                  version: 1
                servers:
                  - url: https://api.example.com
                components:
                  securitySchemes:
                    apiKeyAuth:
                      type: apiKey
                      in: header
                      name: X-API-KEY
                paths:
                  /data:
                    get:
                      operationId: getData
                      security:
                        - apiKeyAuth: []
                      responses:
                        '200':
                          description: ok
                """;
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(apiKeySpec), null);
        assertEquals("apiKey", result.drafts().get(0).authType());
        assertEquals("X-API-KEY", result.drafts().get(0).auth().get("apiKey"));
    }

    @Test
    void baseUrlOverrideWinsOverServers() {
        OpenApiImporter imp = new OpenApiImporter();
        OpenApiImporter.Result result = imp.importFrom(imp.parseForTest(YAML_SPEC), "https://override.example.com/v9");
        assertTrue(result.drafts().stream().allMatch(d -> d.url().startsWith("https://override.example.com/v9")));
    }

    @Test
    void importFromUrlWorks() throws Exception {
        // verify the public URL path dispatches through a local fake server
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/spec.yaml", ctx -> {
            var body = YAML_SPEC.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ctx.getResponseHeaders().add("Content-Type", "application/yaml");
            ctx.sendResponseHeaders(200, body.length);
            try (var os = ctx.getResponseBody()) { os.write(body); } catch (Exception ignored) { }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/spec.yaml";
            OpenApiImporter imp = new OpenApiImporter();
            OpenApiImporter.Result result = imp.importFrom(url, null, OpenApiImporter.Input.URL);
            assertEquals(2, result.drafts().size());
        } finally {
            server.stop(0);
        }
    }
}
