package ponto.application.usecase.company;

import ponto.application.port.in.company.ActivateCompanyUseCase;
import ponto.application.port.out.CompanyRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.company.Company;

public final class ActivateCompanyInteractor implements ActivateCompanyUseCase {
    private final CompanyRepository repo;
    private final ReadCachePort cache;

    public ActivateCompanyInteractor(CompanyRepository repo, ReadCachePort cache) {
        this.repo = repo;
        this.cache = cache;
    }

    @Override
    public Company execute(int id) {
        repo.activate(id);
        Company active = repo.active();
        cache.invalidateDomain(CacheDomain.COMPANY);
        return active;
    }
}
