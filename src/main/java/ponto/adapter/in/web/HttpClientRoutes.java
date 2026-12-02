package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.application.port.in.CompanyScope;

import java.util.function.Function;

/** Authenticated GET/PUT of the shared ponto-http collection (DB-backed). */
final class HttpClientRoutes {
    private final Function<Context, CompanyScope> scope;

    HttpClientRoutes(Function<Context, CompanyScope> scope) {
        this.scope = scope;
    }

    void register(Javalin app) {
        app.get("/api/http-client/collection", this::get);
        app.put("/api/http-client/collection", this::put);
    }

    private void get(Context ctx) {
        ctx.json(scope.apply(ctx).getHttpClientCollection().execute());
    }

    private void put(Context ctx) {
        String raw = ctx.body();
        ctx.json(scope.apply(ctx).saveHttpClientCollection().execute(raw));
    }
}
