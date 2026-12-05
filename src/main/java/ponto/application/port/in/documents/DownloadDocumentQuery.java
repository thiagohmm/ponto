package ponto.application.port.in.documents;

public interface DownloadDocumentQuery {
    byte[] download(int id);
}