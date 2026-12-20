package ponto.tools.http.application.port.in;

import java.util.List;
import java.util.Map;

/**
 * Read side of the monitors: list with health indicators and 24h stats,
 * single monitor detail, execution history and incident list.
 */
public interface GetMonitorsQuery {

    /** All monitors with state, last/next run and 24h availability/latency stats. */
    List<Map<String, Object>> list();

    /** One monitor view; throws {@code MonitorNotFoundException} when missing. */
    Map<String, Object> get(String id);

    /** Recent runs, newest first, up to {@code limit}. */
    List<Map<String, Object>> history(String id, int limit);

    /** DOWN episodes (open ones have {@code endedAt} null), newest first. */
    List<Map<String, Object>> incidents(String id);
}
