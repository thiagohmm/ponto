package ponto.application.port.in.company;

import ponto.domain.model.company.Company;

public interface UpdateCompanyUseCase {
    Company execute(int id, String name, String off, String daily, String bankPeriod, String tolerance);
}
