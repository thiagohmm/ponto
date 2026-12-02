package ponto.tools.http.application.port.out;

import ponto.tools.http.domain.HttpModels;

public interface OpenApiParserPort {
    HttpModels.OpenApiResult importFrom(String source, String baseUrl, HttpModels.OpenApiInput input);
}
