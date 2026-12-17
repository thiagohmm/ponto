package ponto.application.port.in.company;

import ponto.domain.model.company.Company;
import java.util.List;

public interface ListCompaniesQuery {
    List<Company> execute();
}
