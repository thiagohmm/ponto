package ponto.application.port.in.config;

import ponto.domain.model.company.ConfigView;
import java.util.function.Consumer;

public interface UpdateConfigUseCase {
    ConfigView execute(String who, String off, String daily, boolean vacuum, Consumer<String> bad);
    void markAsked();
}
