package avalon;

import java.util.*;
import java.util.regex.*;

/** Small JSON writer/parser: no third-party dependencies, strict parse + tolerant LLM object extraction. */
public final class Json {
    private static final Pattern THINK_CLOSED = Pattern.compile("(?is)<think>.*?</think>");
    private static final Pattern SEAT_TOKEN = Pattern.compile("^\\s*(?:seat\\s*)?#?([1-6])号?\\s*$", Pattern.CASE_INSENSITIVE);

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

    /**
     * Extracts and parses a JSON object from LLM output that may contain thinking blocks,
     * Markdown code fences, surrounding explanation text, trailing commas, or single quotes.
     */
    @SuppressWarnings("unchecked")
    public static Map<?,?> extractObject(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 200_000) return null;
        String cleaned = THINK_CLOSED.matcher(raw).replaceAll(" ").strip();
        int openThink = cleaned.toLowerCase(Locale.ROOT).indexOf("<think>");
        if (openThink >= 0) {
            int braceAfter = cleaned.indexOf('{', openThink);
            cleaned = braceAfter >= 0 ? cleaned.substring(braceAfter).strip() : cleaned.substring(0, openThink).strip();
        }
        if (cleaned.startsWith("```")) {
            int firstFenceEnd = cleaned.indexOf('\n');
            int lastFence = cleaned.lastIndexOf("```");
            if (lastFence > 3) {
                if (firstFenceEnd >= 0 && firstFenceEnd < lastFence) {
                    cleaned = cleaned.substring(firstFenceEnd + 1, lastFence).strip();
                } else {
                    cleaned = cleaned.substring(3, lastFence).replaceFirst("^(?i)json\\s*", "").strip();
                }
            }
        }
        Map<?,?> direct = tryParseMap(cleaned);
        if (direct != null) return direct;

        List<String> candidates = findBalancedObjects(cleaned);
        for (int i = candidates.size() - 1; i >= 0; i--) {
            Map<?,?> m = tryParseMap(candidates.get(i));
            if (m != null && !m.isEmpty()) return m;
        }
        return null;
    }

    private static Map<?,?> tryParseMap(String candidate) {
        if (candidate == null || candidate.isBlank()) return null;
        try {
            Object parsed = parse(candidate.strip());
            if (parsed instanceof Map<?,?> map) return map;
        } catch (Exception ignored) {}
        try {
            String repaired = repairJson(candidate.strip());
            Object parsed = parse(repaired);
            if (parsed instanceof Map<?,?> map) return map;
        } catch (Exception ignored) {}
        return null;
    }

    private static List<String> findBalancedObjects(String text) {
        List<String> results = new ArrayList<>();
        int n = text.length();
        for (int i = 0; i < n; i++) {
            if (text.charAt(i) != '{') continue;
            int depth = 0;
            boolean inStr = false;
            char quoteChar = 0;
            boolean escaped = false;
            for (int j = i; j < n; j++) {
                char c = text.charAt(j);
                if (inStr) {
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == quoteChar) {
                        inStr = false;
                    }
                } else {
                    if (c == '"' || c == '\'') {
                        inStr = true;
                        quoteChar = c;
                    } else if (c == '{') {
                        depth++;
                    } else if (c == '}') {
                        depth--;
                        if (depth == 0) {
                            results.add(text.substring(i, j + 1));
                            break;
                        }
                    }
                }
            }
        }
        return results;
    }

    private static String repairJson(String s) {
        String r = s.strip();
        // Replace full-width punctuation outside strings if model emitted Chinese colons/commas in JSON
        r = r.replace('“', '"').replace('”', '"');
        // Convert single-quoted strings/keys to double-quoted when no double quotes exist
        if (!r.contains("\"") && r.contains("'")) {
            r = r.replace('\'', '"');
        }
        // Quote unquoted simple identifier keys like {approve: true} or {team: [1,2]}
        r = r.replaceAll("([{,]\\s*)([A-Za-z_][A-Za-z0-9_]*)(\\s*:)", "$1\"$2\"$3");
        // Normalize Python/capitalized boolean/null literals
        r = r.replaceAll(":\\s*True\\b", ":true")
             .replaceAll(":\\s*False\\b", ":false")
             .replaceAll(":\\s*None\\b", ":null");
        // Remove trailing commas before } or ]
        r = r.replaceAll(",\\s*([}\\]])", "$1");
        return r;
    }

    public static Boolean extractBoolean(Map<?,?> map, String key, String trueWord, String falseWord) {
        if (map == null || map.isEmpty()) return null;
        Object v = map.get(key);
        if (v == null) {
            for (String alt : List.of("decision", "vote", "result", "choice", "value")) {
                if (map.containsKey(alt)) { v = map.get(alt); break; }
            }
        }
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) {
            if (n.intValue() == 1) return Boolean.TRUE;
            if (n.intValue() == 0) return Boolean.FALSE;
        }
        if (v instanceof String s) {
            String norm = s.strip().toLowerCase(Locale.ROOT);
            if (norm.equals("true") || norm.equals("yes") || norm.equals("1") ||
                (trueWord != null && norm.equals(trueWord.toLowerCase(Locale.ROOT)))) return Boolean.TRUE;
            if (norm.equals("false") || norm.equals("no") || norm.equals("0") ||
                (falseWord != null && norm.equals(falseWord.toLowerCase(Locale.ROOT)))) return Boolean.FALSE;
        }
        return null;
    }

    public static Integer extractSeatInt(Object raw) {
        if (raw instanceof Number n) {
            if (n.doubleValue() == n.intValue()) return n.intValue();
            return null;
        }
        if (raw instanceof String s) {
            Matcher m = SEAT_TOKEN.matcher(s);
            if (m.matches()) {
                try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
            }
        }
        return null;
    }

    public static List<Integer> extractSeatList(Map<?,?> map, String key) {
        if (map == null || map.isEmpty()) return null;
        Object raw = map.get(key);
        if (raw == null) {
            for (String alt : List.of("members", "seats", "players", "proposal")) {
                if (map.containsKey(alt)) { raw = map.get(alt); break; }
            }
        }
        if (raw instanceof List<?> list) {
            List<Integer> out = new ArrayList<>(list.size());
            for (Object item : list) {
                Integer v = extractSeatInt(item);
                if (v == null) return null;
                out.add(v);
            }
            return out;
        }
        if (raw instanceof String s) {
            String body = s.strip();
            if (body.startsWith("[") && body.endsWith("]")) body = body.substring(1, body.length() - 1).strip();
            if (body.isBlank()) return List.of();
            String[] parts = body.split("[,，、\\s]+");
            List<Integer> out = new ArrayList<>(parts.length);
            for (String p : parts) {
                Integer v = extractSeatInt(p);
                if (v == null) return null;
                out.add(v);
            }
            return out;
        }
        return null;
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
                    if(out.containsKey(key))throw new IllegalArgumentException("Duplicate JSON key");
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
