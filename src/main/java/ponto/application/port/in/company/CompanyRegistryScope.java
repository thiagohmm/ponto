package ponto.application.port.in.company;

/** Inbound ports for the company registry context. */
public interface CompanyRegistryScope {
    CreateCompanyUseCase createCompany();
    UpdateCompanyUseCase updateCompany();
    DeleteCompanyUseCase deleteCompany();
    ActivateCompanyUseCase activateCompany();
    ListCompaniesQuery listCompanies();
    GetCompanyQuery getCompany();
}
