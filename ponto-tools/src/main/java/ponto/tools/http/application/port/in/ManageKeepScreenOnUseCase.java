package ponto.tools.http.application.port.in;

import java.util.Map;

public interface ManageKeepScreenOnUseCase {
    Map<String, Object> status();
    Map<String, Object> setEnabled(boolean enabled);
}
