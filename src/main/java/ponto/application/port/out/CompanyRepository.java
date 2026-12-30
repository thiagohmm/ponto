package ponto.application.port.out;

import ponto.domain.model.company.Company;
import java.util.List;

/** Outbound port for workplace/company persistence. */
public interface CompanyRepository {
    List<Company> list();
    Company byId(int id);
    Company active();
    Company create(String name, String off, String daily, String bankPeriod, String tolerance);
    Company update(int id, String name, String off, String daily, String bankPeriod, String tolerance);
    void activate(int id);
    void delete(int id);
}
