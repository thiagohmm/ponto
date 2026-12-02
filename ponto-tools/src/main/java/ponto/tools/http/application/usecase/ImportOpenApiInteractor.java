package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ImportOpenApiUseCase;
import ponto.tools.http.application.port.out.OpenApiParserPort;
import ponto.tools.http.domain.HttpModels;

public final class ImportOpenApiInteractor implements ImportOpenApiUseCase {
    private final OpenApiParserPort parser;
    public ImportOpenApiInteractor(OpenApiParserPort parser) { this.parser = parser; }
    @Override
    public HttpModels.OpenApiResult execute(String source, String baseUrl, HttpModels.OpenApiInput input) {
        return parser.importFrom(source, baseUrl, input);
    }
}
