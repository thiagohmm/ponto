package ponto.application.usecase.company;

import ponto.application.port.in.company.DeleteCompanyUseCase;
import ponto.application.port.out.CompanyRepository;
import ponto.application.port.out.ReadCachePort;

import java.util.function.IntConsumer;

public final class DeleteCompanyInteractor implements DeleteCompanyUseCase {
    private final CompanyRepository repo;
    private final ReadCachePort cache;
    private final IntConsumer onScopeEvict;

    public DeleteCompanyInteractor(CompanyRepository repo, ReadCachePort cache, IntConsumer onScopeEvict) {
        this.repo = repo;
        this.cache = cache;
        this.onScopeEvict = onScopeEvict;
    }

    @Override
    public void execute(int id) {
        repo.delete(id);
        onScopeEvict.accept(id);
        cache.invalidateAll();
    }
}
