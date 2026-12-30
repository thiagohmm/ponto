package ponto.application.usecase.company;

import ponto.application.port.in.company.UpdateCompanyUseCase;
import ponto.application.port.out.CompanyRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.company.Company;

public final class UpdateCompanyInteractor implements UpdateCompanyUseCase {
    private final CompanyRepository repo;
    private final ReadCachePort cache;

    public UpdateCompanyInteractor(CompanyRepository repo, ReadCachePort cache) {
        this.repo = repo;
        this.cache = cache;
    }

    @Override
    public Company execute(int id, String name, String off, String daily, String bankPeriod, String tolerance) {
        Company c = repo.update(id, name, off, daily, bankPeriod, tolerance);
        cache.invalidate(id, CacheDomain.TIMESHEET, CacheDomain.DIARIO);
        cache.invalidateDomain(CacheDomain.COMPANY);
        return c;
    }
}
