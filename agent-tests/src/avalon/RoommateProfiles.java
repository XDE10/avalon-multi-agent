package avalon;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Explicitly fictional role-playing profiles. No inference about the actual people behind the names.
 * Seat personality persists across games; secret Avalon roles are reshuffled every game.
 * Load exactly five source-of-truth profiles from config/roommates.json.
 */
final class RoommateProfiles {
    record Profile(int seat,String name,String code,String title,
                   String reasoningStyle,String evidencePreference,String debateStyle,String trustStyle,
                   String speechStyle,String humor,String weakness,String tempo,String analysisDepth,
                   double evidenceRigor,double risk,double initiative,double agreeableness,double volatility,
                   List<String> catchphrases,List<String> fallbackLines,Map<String,String> roleStrategies) {
        String roleStrategy(String role) {return ("SERVANT_1".equals(role)||"SERVANT_2".equals(role)) ? roleStrategies.get("SERVANT") : roleStrategies.getOrDefault(role,"");}
        String prompt(String role) {
            return "【长期稳定的虚构室友人格】你是"+name+"（"+title+"）。"+
                "思考方式："+reasoningStyle+"。证据习惯："+evidencePreference+
                "。语言风格："+speechStyle+"。语速："+tempo+
                "。发生冲突："+debateStyle+"。信任他人："+trustStyle+
                "。幽默："+humor+"。典型盲区："+weakness+
                "。推理复杂度："+analysisDepth+
                "。偶尔可用的口头习惯："+String.join("、",catchphrases)+
                "。不得每句话复述口头禅，也不要像解题报告或审判官一样讲话。"+
                "【你本局身份专属打法】"+roleStrategy(role)+
                "。你可自然犯错、犹豫或调整立场，但转换立场要有公开理由。永远不能无证据凭空指认身份。";
        }
    }
    private static final Map<Integer,Profile> DATA=load();
    private RoommateProfiles(){}
    static Profile get(int seat) {
        Profile p=DATA.get(seat);
        if(p==null)throw new IllegalArgumentException("AI 席位必须为 2..6："+seat);
        return p;
    }
    static Collection<Profile> all(){return DATA.values();}
    private static Map<Integer,Profile> load(){
        Path file=resolveFile();
        try{
            Object parsed=Json.parse(Files.readString(file,StandardCharsets.UTF_8));
            if(!(parsed instanceof Map<?,?> root))throw new IllegalArgumentException("人格配置顶层必须是对象");
            if(!(root.get("profiles") instanceof List<?> list)||list.size()!=5)throw new IllegalArgumentException("人格配置必须恰好有五项");
            LinkedHashMap<Integer,Profile> entries=new LinkedHashMap<>();
            for(Object entry:list){
                Map<?,?> m=map(entry,"profile");
                int seat=((Number)m.get("seat")).intValue();
                if(seat<2||seat>6||entries.containsKey(seat))throw new IllegalArgumentException("人格配置席位重复或越界："+seat);
                Map<?,?> rawRoles=map(m.get("roleStrategies"),"roleStrategies");
                LinkedHashMap<String,String> roles=new LinkedHashMap<>();
                for(String role:List.of("MERLIN","PERCIVAL","SERVANT","MORGANA","ASSASSIN")){
                    String description=string(rawRoles,role);
                    if(description.length()<15)throw new IllegalArgumentException("缺少身份策略："+seat+" "+role);
                    roles.put(role,description);
                }
                Profile p=new Profile(seat,string(m,"name"),string(m,"code"),string(m,"title"),
                    string(m,"reasoningStyle"),string(m,"evidencePreference"),string(m,"debateStyle"),
                    string(m,"trustStyle"),string(m,"speechStyle"),string(m,"humor"),
                    string(m,"weakness"),string(m,"tempo"),string(m,"analysisDepth"),
                    metric(m,"evidenceRigor"),metric(m,"risk"),metric(m,"initiative"),
                    metric(m,"agreeableness"),metric(m,"volatility"),
                    strings(m,"catchphrases",3),strings(m,"fallbackLines",5),Map.copyOf(roles));
                entries.put(seat,p);
            }
            return Collections.unmodifiableMap(entries);
        }catch(IOException e){throw new IllegalStateException("无法加载五位虚构室友的人格配置："+file,e);}
    }
    private static Path resolveFile(){
        String explicit=System.getProperty("avalon.personas.file",System.getenv().getOrDefault("AVALON_PERSONAS_FILE",""));
        if(!explicit.isBlank())return Path.of(explicit).toAbsolutePath().normalize();
        Path cwd=Path.of("config","roommates.json").toAbsolutePath();
        if(Files.isRegularFile(cwd))return cwd;
        try{
            Path classes=Path.of(RoommateProfiles.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path project=classes.resolve("../config/roommates.json").normalize();
            if(Files.isRegularFile(project))return project;
        }catch(Exception ignored){}
        return cwd;
    }
    private static Map<?,?> map(Object value,String field){
        if(value instanceof Map<?,?> m)return m;
        throw new IllegalArgumentException("无效配置字段："+field);
    }
    private static String string(Map<?,?> m,String key){
        Object value=m.get(key);
        if(value instanceof String s && !s.isBlank() && s.length()<2000)return s;
        throw new IllegalArgumentException("人格字段缺失或过长："+key);
    }
    private static double metric(Map<?,?> m,String key){
        Object value=m.get(key);
        if(value instanceof Number n){double v=n.doubleValue();if(Double.isFinite(v)&&v>=0&&v<=1)return v;}
        throw new IllegalArgumentException("人格参数应为 0..1："+key);
    }
    private static List<String> strings(Map<?,?> m,String key,int minimum){
        Object value=m.get(key);
        if(!(value instanceof List<?> xs) || xs.size()<minimum || xs.size()>30)throw new IllegalArgumentException("人格语料长度不合规："+key);
        ArrayList<String> result=new ArrayList<>();
        for(Object x:xs){if(!(x instanceof String s)||s.isBlank()||s.length()>200)throw new IllegalArgumentException("不合法的人格语料："+key);result.add(s);}
        return List.copyOf(result);
    }
}
