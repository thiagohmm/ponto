package ponto.domain.model.monitor;
import java.util.*;
import java.util.regex.*;
public final class RequestResolver {
  private RequestResolver(){}
  public record Resolved(String method,String url,List<Map.Entry<String,String>> headers,String body) {}
  private static final Pattern VAR=Pattern.compile("\\{\\{\\s*([\\w.\\-]+)\\s*\\}}");
  public static String interpolate(String s, Map<String,String> vars){ if(s==null) return null; Matcher m=VAR.matcher(s); StringBuffer b=new StringBuffer(); while(m.find()) m.appendReplacement(b, Matcher.quoteReplacement(vars.getOrDefault(m.group(1), m.group(0)))); m.appendTail(b); return b.toString(); }
  @SuppressWarnings("unchecked")
  public static Resolved resolve(Map<String,Object> collection, String requestId, String environmentId){
    if(collection==null||requestId==null) return null;
    Map<String,String> vars=new LinkedHashMap<>();
    asStrings(collection.get("collectionVariables")).forEach(vars::put);
    String envId=(environmentId!=null&&!environmentId.isBlank())?environmentId:str(collection.get("activeEnvironmentId"));
    for(Map<String,Object> e: asMaps(collection.get("environments"))) if(envId!=null&&envId.equals(str(e.get("id")))){ asStrings(e.get("variables")).forEach(vars::put); break; }
    Map<String,Object> item=null;
    for(Map<String,Object> it: asMaps(collection.get("items"))) if(requestId.equals(str(it.get("id")))){ item=it; break; }
    if(item==null) return null;
    asStrings(item.get("vars")).forEach(vars::put);
    String method=interpolate(str(item.get("method")),vars); if(method==null||method.isBlank()) method="GET";
    List<Map.Entry<String,String>> headers=new ArrayList<>();
    for(Map<String,Object> h: asMaps(item.get("headers"))){ Boolean en=h.get("enabled")==null?Boolean.TRUE:asBool(h.get("enabled")); if(en==null||!en) continue;
      String n=interpolate(str(h.get("name")),vars); if(n==null||n.isBlank()) continue; headers.add(Map.entry(n, interpolate(str(h.get("value")),vars))); }
    if(item.get("auth") instanceof Map<?,?> a){ Map<String,Object> auth=(Map<String,Object>)a; String type=str(auth.get("type"));
      if("bearer".equalsIgnoreCase(type)&&str(auth.get("token"))!=null) headers.add(Map.entry("Authorization","Bearer "+interpolate(str(auth.get("token")),vars)));
      else if("basic".equalsIgnoreCase(type)&&str(auth.get("username"))!=null) headers.add(Map.entry("Authorization","Basic "+Base64.getEncoder().encodeToString((interpolate(str(auth.get("username")),vars)+":"+interpolate(str(auth.get("password")),vars)).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
      else if("apiKey".equalsIgnoreCase(type)||"apikey".equalsIgnoreCase(type)){ String k=interpolate(str(auth.get("key")),vars); if(k!=null) headers.add(Map.entry(str(auth.get("header"))==null?"X-API-Key":str(auth.get("header")), interpolate(str(auth.get("value")),vars))); }
    }
    String body=interpolate(str(item.get("body")),vars);
    return new Resolved(method.toUpperCase(Locale.ROOT), interpolate(str(item.get("url")),vars), headers, body);
  }
  static String str(Object o){ return o==null?null:String.valueOf(o); }
  static Boolean asBool(Object o){ return o instanceof Boolean b?b: o==null?null:Boolean.valueOf(String.valueOf(o)); }
  @SuppressWarnings("unchecked") static List<Map<String,Object>> asMaps(Object o){ List<Map<String,Object>> out=new ArrayList<>(); if(o instanceof List<?> l) for(Object e:l) if(e instanceof Map<?,?> m) out.add((Map<String,Object>)m); return out; }
  @SuppressWarnings("unchecked") static Map<String,String> asStrings(Object o){ Map<String,String> out=new LinkedHashMap<>(); if(o instanceof Map<?,?> m) for(Map.Entry<?,?> e:m.entrySet()) out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue())); return out; }
}
