package ponto.application.usecase.company;

import ponto.application.port.in.company.CreateCompanyUseCase;
import ponto.application.port.out.CompanyRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.company.Company;

public final class CreateCompanyInteractor implements CreateCompanyUseCase {
    private final CompanyRepository repo;
    private final ReadCachePort cache;

    public CreateCompanyInteractor(CompanyRepository repo, ReadCachePort cache) {
        this.repo = repo;
        this.cache = cache;
    }

    @Override
    public Company execute(String name, String off, String daily, String bankPeriod, String tolerance) {
        Company c = repo.create(name, off, daily, bankPeriod, tolerance);
        cache.invalidateDomain(CacheDomain.COMPANY);
        return c;
    }
}
