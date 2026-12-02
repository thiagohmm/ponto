package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageKeepScreenOnUseCase;
import ponto.tools.http.application.port.out.SystemAwakePort;

import java.util.LinkedHashMap;
import java.util.Map;

public final class KeepScreenOnInteractor implements ManageKeepScreenOnUseCase {
    private final SystemAwakePort awake;
    public KeepScreenOnInteractor(SystemAwakePort awake) { this.awake = awake; }

    @Override
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("supported", awake != null && awake.isSupported());
        out.put("active", awake != null && awake.isActive());
        out.put("starting", awake != null && awake.isStarting());
        String err = awake == null ? null : awake.lastError();
        if (err != null && !err.isBlank()) out.put("error", err);
        return out;
    }

    @Override
    public Map<String, Object> setEnabled(boolean enabled) {
        if (awake != null) {
            if (enabled) awake.start();
            else awake.stop();
        }
        return status();
    }
}
