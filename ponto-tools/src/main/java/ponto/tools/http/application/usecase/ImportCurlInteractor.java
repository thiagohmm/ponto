package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ImportCurlUseCase;
import ponto.tools.http.domain.CurlParser;

public final class ImportCurlInteractor implements ImportCurlUseCase {
    @Override public CurlParser.Draft execute(String rawCurl) { return CurlParser.parse(rawCurl); }
}
