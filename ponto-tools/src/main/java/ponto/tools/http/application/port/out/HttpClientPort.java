package ponto.tools.http.application.port.out;

import ponto.tools.http.domain.HttpModels;

public interface HttpClientPort {
    HttpModels.HttpResponse send(HttpModels.HttpRequest req);
}
