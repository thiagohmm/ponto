package ponto.application.port.in.sqlclient;

import java.util.Map;

public interface GetSqlClientConnectionsQuery {
    Map<String, Object> execute();
}
