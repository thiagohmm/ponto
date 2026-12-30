package ponto.application.port.in.company;

import ponto.domain.model.company.Company;

public interface CreateCompanyUseCase {
    Company execute(String name, String off, String daily, String bankPeriod, String tolerance);
}
