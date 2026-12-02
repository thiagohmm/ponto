package ponto.application.port.in.company;

import ponto.domain.model.Company;

public interface GetCompanyQuery {
    Company active();
    Company byId(int id);
}
