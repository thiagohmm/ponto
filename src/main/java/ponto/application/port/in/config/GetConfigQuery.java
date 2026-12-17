package ponto.application.port.in.config;

import ponto.domain.model.company.ConfigView;
import java.nio.file.Path;
import java.util.function.Consumer;

public interface GetConfigQuery {
    ConfigView execute();
    String who();
    String rawWho();
    String rawOff();
    String dbPath();
    boolean asked();
    Path dataDir();
    void registerOff();
    void registerOff(Consumer<String> bad);
}
