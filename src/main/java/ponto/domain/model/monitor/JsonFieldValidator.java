package ponto.domain.model.monitor;
import java.util.*;
public final class JsonFieldValidator {
  private JsonFieldValidator(){}
  /** Returns null when validation does not apply, else true/false. */
  public static Boolean check(String body, String path, String expected){
    if(path==null||path.isBlank()||expected==null) return null;
    try {
      Object root=new Parser(body).parse();
      String p=path.startsWith("$.")?path.substring(2):path.startsWith("$")?path.substring(1):path;
      Object cur=root;
      for(String seg:p.split("\\.")){
        if(cur instanceof Map<?,?> m){ cur=m.get(seg); if(cur==null) return false; }
        else if(cur instanceof List<?> l && seg.matches("\\d+")){ int i=Integer.parseInt(seg); if(i>=l.size()) return false; cur=l.get(i); }
        else return false;
      }
      return scalar(cur).equals(expected);
    } catch(Exception e){ return false; }
  }
  static String scalar(Object v){
    if(v==null) return "null"; if(v instanceof Boolean b) return b.toString();
    if(v instanceof Number n){ return n.doubleValue()==Math.rint(n.doubleValue())&&Math.abs(n.doubleValue())<1e15?Long.toString(n.longValue()):n.toString(); }
    return String.valueOf(v);
  }
  static final class Parser {
    private final String s; private int i;
    Parser(String s){ this.s=s==null?"":s; }
    Object parse(){ Object v=value(); skip(); if(i!=s.length()) throw new IllegalArgumentException("trailing"); return v; }
    void skip(){ while(i<s.length()&&Character.isWhitespace(s.charAt(i))) i++; }
    Object value(){ skip(); if(i>=s.length()) throw new IllegalArgumentException("eof");
      return switch(s.charAt(i)){ case '{'->object(); case '['->array(); case '"'->string(); case 't'->literal("true",Boolean.TRUE); case 'f'->literal("false",Boolean.FALSE); case 'n'->literal("null",null); default->number(); }; }
    Object literal(String w,Object v){ if(!s.startsWith(w,i)) throw new IllegalArgumentException("bad literal"); i+=w.length(); return v; }
    Map<String,Object> object(){ i++; Map<String,Object> m=new LinkedHashMap<>(); skip(); if(i<s.length()&&s.charAt(i)=='}'){i++;return m;}
      while(true){ skip(); String k=string(); skip(); if(s.charAt(i)!=':') throw new IllegalArgumentException("colon"); i++; m.put(k,value()); skip(); if(s.charAt(i)==','){i++;continue;} if(s.charAt(i)=='}'){i++;return m;} throw new IllegalArgumentException("object"); } }
    List<Object> array(){ i++; List<Object> l=new ArrayList<>(); skip(); if(i<s.length()&&s.charAt(i)==']'){i++;return l;}
      while(true){ l.add(value()); skip(); if(s.charAt(i)==','){i++;continue;} if(s.charAt(i)==']'){i++;return l;} throw new IllegalArgumentException("array"); } }
    String string(){ if(s.charAt(i)!='"') throw new IllegalArgumentException("string"); i++; StringBuilder b=new StringBuilder();
      while(i<s.length()){ char c=s.charAt(i++); if(c=='"') return b.toString(); if(c=='\\'){ char e=s.charAt(i++); switch(e){ case 'n'->b.append('\n'); case 't'->b.append('\t'); case 'r'->b.append('\r'); case 'u'->{b.append((char)Integer.parseInt(s.substring(i,i+4),16)); i+=4;} default->b.append(e);} } else b.append(c);} throw new IllegalArgumentException("unterminated"); }
    Number number(){ int st=i; while(i<s.length()&&"-+0123456789.eE".indexOf(s.charAt(i))>=0) i++; try{ return Double.parseDouble(s.substring(st,i)); }catch(Exception e){ throw new IllegalArgumentException("number"); } }
  }
}
