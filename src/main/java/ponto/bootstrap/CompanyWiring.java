package ponto.bootstrap;

import ponto.application.port.in.company.*;
import ponto.application.port.out.CompanyRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.usecase.company.*;

import java.util.function.IntConsumer;

/** Composition root for the company registry context. */
final class CompanyWiring {

    private final CreateCompanyUseCase createCompany;
    private final UpdateCompanyUseCase updateCompany;
    private final DeleteCompanyUseCase deleteCompany;
    private final ActivateCompanyUseCase activateCompany;
    private final ListCompaniesQuery listCompanies;
    private final GetCompanyQuery getCompany;

    CompanyWiring(CompanyRepository repo, ReadCachePort cache, IntConsumer onScopeEvict) {
        this.createCompany = new CreateCompanyInteractor(repo, cache);
        this.updateCompany = new UpdateCompanyInteractor(repo, cache);
        this.deleteCompany = new DeleteCompanyInteractor(repo, cache, onScopeEvict);
        this.activateCompany = new ActivateCompanyInteractor(repo, cache);
        this.listCompanies = new ListCompaniesInteractor(repo);
        this.getCompany = new GetCompanyInteractor(repo);
    }

    CreateCompanyUseCase createCompany() { return createCompany; }
    UpdateCompanyUseCase updateCompany() { return updateCompany; }
    DeleteCompanyUseCase deleteCompany() { return deleteCompany; }
    ActivateCompanyUseCase activateCompany() { return activateCompany; }
    ListCompaniesQuery listCompanies() { return listCompanies; }
    GetCompanyQuery getCompany() { return getCompany; }
}
