package ponto.tools.http.application.port.in;

import ponto.tools.http.domain.CurlParser;

public interface ImportCurlUseCase {
    CurlParser.Draft execute(String rawCurl);
}
