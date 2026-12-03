package ponto.adapter.in.web;

import io.javalin.Javalin;
import io.javalin.http.Context;
import ponto.application.port.in.CompanyScope;

import java.util.function.Function;

/** Authenticated GET/PUT of the shared ponto-sql connections (DB-backed). */
final class SqlClientRoutes {
    private final Function<Context, CompanyScope> scope;

    SqlClientRoutes(Function<Context, CompanyScope> scope) {
        this.scope = scope;
    }

    void register(Javalin app) {
        app.get("/api/sql-client/connections", this::get);
        app.put("/api/sql-client/connections", this::put);
    }

    private void get(Context ctx) {
        ctx.json(scope.apply(ctx).getSqlClientConnections().execute());
    }

    private void put(Context ctx) {
        String raw = ctx.body();
        ctx.json(scope.apply(ctx).saveSqlClientConnections().execute(raw));
    }
}
