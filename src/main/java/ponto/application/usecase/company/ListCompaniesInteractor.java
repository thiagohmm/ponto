package ponto.application.usecase.company;

import ponto.application.port.in.company.ListCompaniesQuery;
import ponto.application.port.out.CompanyRepository;
import ponto.domain.model.company.Company;
import java.util.List;

public final class ListCompaniesInteractor implements ListCompaniesQuery {
    private final CompanyRepository repo;
    public ListCompaniesInteractor(CompanyRepository repo) { this.repo = repo; }
    @Override public List<Company> execute() { return repo.list(); }
}
