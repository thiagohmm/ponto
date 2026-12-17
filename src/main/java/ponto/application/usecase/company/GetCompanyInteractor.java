package ponto.application.usecase.company;

import ponto.application.port.in.company.GetCompanyQuery;
import ponto.application.port.out.CompanyRepository;
import ponto.domain.model.company.Company;

public final class GetCompanyInteractor implements GetCompanyQuery {
    private final CompanyRepository repo;
    public GetCompanyInteractor(CompanyRepository repo) { this.repo = repo; }
    @Override public Company active() { return repo.active(); }
    @Override public Company byId(int id) { return repo.byId(id); }
}
