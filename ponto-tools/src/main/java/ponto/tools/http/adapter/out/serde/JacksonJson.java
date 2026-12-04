package ponto.tools.http.adapter.out.serde;

import ponto.tools.http.application.port.out.JsonPort;

/** Jackson-backed {@link JsonPort} implementation. */
public final class JacksonJson implements JsonPort {
    private final tools.jackson.databind.json.JsonMapper mapper = new tools.jackson.databind.json.JsonMapper();

    @Override
    public Object parse(String text) {
        if (text == null || text.isBlank()) return null;
        return mapper.readValue(text, Object.class);
    }
}