package ponto.application.port.in.diario;

import ponto.application.port.out.AiAssistPort;
import ponto.domain.model.diario.DigestView;
import java.time.LocalDate;

public interface GenerateDailyDigestUseCase {
    DigestView execute(LocalDate dia);
    DigestView execute(LocalDate dia, AiAssistPort overrideAssist);
}
