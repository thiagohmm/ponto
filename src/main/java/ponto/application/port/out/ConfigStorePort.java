package ponto.application.port.out;

/** Outbound port for global key-value application settings. */
public interface ConfigStorePort {
    String get(String key, String fallback);
    void set(String key, String value);
}
