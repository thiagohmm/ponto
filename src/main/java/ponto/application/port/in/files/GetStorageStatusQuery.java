package ponto.application.port.in.files;

public interface GetStorageStatusQuery {
    boolean configured();
    boolean storageUp();
    int pending();
    long maxUploadBytes();
    long maxDocumentBytes();
}
