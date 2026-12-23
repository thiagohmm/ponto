package ponto.domain.model.monitor;
import ponto.domain.exception.Bad;
public record MonitorConfig(String name, String requestId, String environmentId, int intervalSeconds,
    int timeoutSeconds, int expectedStatus, long maxLatencyMs, int failureThreshold, String jsonPath, String jsonExpected) {
  public static MonitorConfig of(String name,String requestId,String environmentId,int intervalSeconds,int timeoutSeconds,
      int expectedStatus,long maxLatencyMs,int failureThreshold,String jsonPath,String jsonExpected){
    if(name==null||name.isBlank()) throw new Bad("Nome do monitor é obrigatório.");
    if(requestId==null||requestId.isBlank()) throw new Bad("Selecione uma requisição existente.");
    if(intervalSeconds<5||intervalSeconds>86400) throw new Bad("Intervalo deve ser entre 5 e 86400 segundos.");
    if(timeoutSeconds<1||timeoutSeconds>300) throw new Bad("Timeout deve ser entre 1 e 300 segundos.");
    if(expectedStatus<100||expectedStatus>599) throw new Bad("Status HTTP esperado inválido.");
    if(maxLatencyMs<0||maxLatencyMs>600_000) throw new Bad("Tempo máximo de resposta inválido.");
    if(failureThreshold<1||failureThreshold>20) throw new Bad("Falhas consecutivas deve ser entre 1 e 20.");
    if((jsonPath==null||jsonPath.isBlank()) != (jsonExpected==null||jsonExpected.isBlank()))
      throw new Bad("Validação JSON requer caminho e valor esperado.");
    return new MonitorConfig(name.trim(),requestId.trim(),environmentId==null?"":environmentId.trim(),
      intervalSeconds,timeoutSeconds,expectedStatus,maxLatencyMs,failureThreshold,
      jsonPath==null?"":jsonPath.trim(), jsonExpected==null?"":jsonExpected.trim());
  }
  public boolean hasJsonCheck(){ return !jsonPath.isBlank(); }
}
