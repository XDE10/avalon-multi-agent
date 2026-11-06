package avalon;

import java.util.*;

/** Small JSON writer/parser: no third-party dependencies and bounded nesting. */
public final class Json {
    private Json() {}
    public static String stringify(Object v) {
        if (v == null) return "null";
        if (v instanceof String s) return "\"" + esc(s) + "\"";
        if (v instanceof Number || v instanceof Boolean) return v.toString();
        if (v instanceof Map<?,?> m) {
            StringJoiner j = new StringJoiner(",", "{", "}");
            for (Map.Entry<?,?> e : m.entrySet()) j.add(stringify(String.valueOf(e.getKey()))+":"+stringify(e.getValue()));
            return j.toString();
        }
        if (v instanceof Iterable<?> a) {
            StringJoiner j = new StringJoiner(",", "[", "]");
            for (Object x : a) j.add(stringify(x));
            return j.toString();
        }
        return stringify(String.valueOf(v));
    }
    private static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 32) b.append(String.format("\\u%04x", (int)c)); else b.append(c); }
            }
        }
        return b.toString();
    }
    public static Object parse(String source) {
        if(source==null || source.length()>2_000_000) throw new IllegalArgumentException("JSON too large");
        Parser p=new Parser(source);
        Object value=p.read(0);
        p.skip();
        if(p.pos!=source.length()) throw new IllegalArgumentException("Trailing JSON");
        return value;
    }
    private static final class Parser {
        private final String text;
        private int pos;
        Parser(String t){text=t;}
        void skip(){while(pos<text.length() && Character.isWhitespace(text.charAt(pos)))pos++;}
        char next(){if(pos>=text.length())throw new IllegalArgumentException("Truncated JSON");return text.charAt(pos++);}
        char peek(){skip();if(pos>=text.length())throw new IllegalArgumentException("Missing JSON value");return text.charAt(pos);}
        void expect(char c){if(next()!=c)throw new IllegalArgumentException("Expected '"+c+"'");}
        Object read(int depth) {
            if(depth>32)throw new IllegalArgumentException("JSON too deeply nested");
            char c=peek();
            if(c=='"')return string();
            if(c=='{'){
                pos++;LinkedHashMap<String,Object> out=new LinkedHashMap<>();
                if(peek()=='}'){pos++;return out;}
                while(true){
                    if(peek()!='"')throw new IllegalArgumentException("Object key required");
                    String key=string();skip();expect(':');
                    out.put(key,read(depth+1));skip();
                    char n=next();if(n=='}')break;if(n!=',')throw new IllegalArgumentException("Bad object separator");
                }
                return out;
            }
            if(c=='['){
                pos++;ArrayList<Object> out=new ArrayList<>();
                if(peek()==']'){pos++;return out;}
                while(true){out.add(read(depth+1));skip();char n=next();if(n==']')break;if(n!=',')throw new IllegalArgumentException("Bad array separator");}
                return out;
            }
            for(String value:List.of("true","false","null")){
                if(text.startsWith(value,pos)){
                    pos+=value.length();return value.equals("true")?Boolean.TRUE:value.equals("false")?Boolean.FALSE:null;
                }
            }
            if(c=='-' || Character.isDigit(c)){
                int start=pos;
                while(pos<text.length() && "-+0123456789.eE".indexOf(text.charAt(pos))>=0)pos++;
                String n=text.substring(start,pos);
                try{
                    if(n.contains(".")||n.contains("e")||n.contains("E"))return Double.valueOf(n);
                    return Long.valueOf(n);
                }
                catch(NumberFormatException ex){throw new IllegalArgumentException("Bad number",ex);}
            }
            throw new IllegalArgumentException("Invalid JSON token");
        }
        String string(){
            expect('"');StringBuilder out=new StringBuilder();
            while(true){
                char c=next();
                if(c=='"')return out.toString();
                if(c<' ')throw new IllegalArgumentException("Control char in JSON string");
                if(c!='\\'){out.append(c);continue;}
                c=next();
                switch(c){
                    case '"','\\','/' -> out.append(c);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if(pos+4>text.length())throw new IllegalArgumentException("Bad Unicode escape");
                        String hex=text.substring(pos,pos+4);pos+=4;
                        try{out.append((char)Integer.parseInt(hex,16));}
                        catch(NumberFormatException ex){throw new IllegalArgumentException("Bad Unicode escape",ex);}
                    }
                    default -> throw new IllegalArgumentException("Bad escape");
                }
            }
        }
    }
}
