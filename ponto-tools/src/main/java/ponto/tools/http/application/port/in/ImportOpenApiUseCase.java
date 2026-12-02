package ponto.tools.http.application.port.in;

import ponto.tools.http.domain.HttpModels;

public interface ImportOpenApiUseCase {
    HttpModels.OpenApiResult execute(String source, String baseUrl, HttpModels.OpenApiInput input);
}
