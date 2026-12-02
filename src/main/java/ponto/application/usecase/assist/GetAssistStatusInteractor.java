package ponto.application.usecase.assist;

import ponto.application.port.in.assist.GetAssistStatusQuery;
import ponto.application.port.out.AiAssistPort;
import java.util.Map;

public final class GetAssistStatusInteractor implements GetAssistStatusQuery {
    private final AiAssistPort assist;
    public GetAssistStatusInteractor(AiAssistPort assist) { this.assist = assist; }
    @Override public Map<String, Object> execute() { return assist.status(); }
}
