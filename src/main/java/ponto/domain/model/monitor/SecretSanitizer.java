package ponto.domain.model.monitor;
import java.util.*;
import java.util.regex.*;
public final class SecretSanitizer {
  private SecretSanitizer(){}
  private static final Pattern[] P = {
    Pattern.compile("(?i)(authorization\\s*[:=]\\s*)(bearer\\s+)?\\S+"),
    Pattern.compile("(?i)(cookie\\s*[:=]\\s*)[^\\r\\n]+"),
    Pattern.compile("(?i)((?:password|passwd|token|api[-_]?key|secret|access[-_]?key|client[-_]?secret)\\s*[:=]\\s*)[^\\s,;\"']+"),
    Pattern.compile("(?i)(bearer\\s+)\\S+"), Pattern.compile("(?i)(basic\\s+)\\S+")};
  public static String sanitize(String msg){
    if(msg==null||msg.isBlank()) return "";
    String s=msg;
    for(Pattern p:P) s=p.matcher(s).replaceAll(m->m.group(1)+"***");
    // Remove URL userinfo and query secrets
    s=s.replaceAll("(?i)(https?://)[^/@\\s]+:[^/@\\s]+@", "$1***@");
    s=s.replaceAll("(?i)([?&](?:password|token|api_key|apikey|secret|access_token|key)=)[^&\\s]+", "$1***");
    return s.length()>200 ? s.substring(0,200)+"…" : s;
  }
  public static boolean isSensitiveHeader(String name){
    return name!=null && Set.of("authorization","cookie","set-cookie","x-api-key","api-key","proxy-authorization").contains(name.toLowerCase(Locale.ROOT));
  }
}
