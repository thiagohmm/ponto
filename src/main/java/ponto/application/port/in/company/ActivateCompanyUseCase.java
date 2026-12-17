package ponto.application.port.in.company;

import ponto.domain.model.company.Company;

public interface ActivateCompanyUseCase {
    Company execute(int id);
}
