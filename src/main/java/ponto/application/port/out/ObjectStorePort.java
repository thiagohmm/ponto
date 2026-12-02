package ponto.application.port.out;

/** Outbound port for binary object storage (MinIO / S3 or test doubles). */
public interface ObjectStorePort {
    boolean up();
    void ensureBucket();
    void put(String key, byte[] body, String contentType);
    byte[] get(String key);
    void delete(String key);
}
