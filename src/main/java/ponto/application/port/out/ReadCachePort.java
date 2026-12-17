package ponto.application.port.out;

import ponto.domain.model.common.CacheDomain;
import java.util.function.Supplier;

/** Outbound port for short-lived read caching partitioned by company and domain. */
public interface ReadCachePort {
    <T> T get(int companyId, CacheDomain domain, String key, Supplier<T> loader);
    void invalidate(int companyId, CacheDomain... domains);
    void invalidateDomain(CacheDomain... domains);
    void invalidateAll();
}
