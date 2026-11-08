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
        /** Layer 2: identical for this seat in every game (no role, no live state). */
        String corePrompt() {
            return "【长期稳定的虚构室友人格】你是"+name+"（"+title+"）。"+
                "思考方式："+reasoningStyle+"。证据习惯："+evidencePreference+
                "。语言风格："+speechStyle+"。语速："+tempo+
                "。发生冲突："+debateStyle+"。信任他人："+trustStyle+
                "。幽默："+humor+"。典型盲区："+weakness+
                "。推理复杂度："+analysisDepth+
                "。偶尔可用的口头习惯："+String.join("、",catchphrases)+
                "。不得每句话复述口头禅，也不要像解题报告或审判官一样讲话。"+
                "你可自然犯错、犹豫或调整立场，但转换立场要有公开理由。永远不能无证据凭空指认身份。";
        }
        /** Layer 3 helper: role-specific play style for this game's secret role. */
        String rolePrompt(String role) {
            return "【你本局身份专属打法】"+roleStrategy(role)+"。";
        }
        String prompt(String role) {
            return corePrompt()+rolePrompt(role);
        }
    }
    private static final Map<Integer,Profile> DATA=load();
    private RoommateProfiles(){}
    static Profile get(int seat) {
        if(seat==1)return SEAT_ONE;
        Profile p=DATA.get(seat);
        if(p==null)throw new IllegalArgumentException("AI 席位必须为 1..6："+seat);
        return p;
    }
    /**
     * Neutral profile used only when seat #1 (normally the human) is driven by a model in
     * automated six-agent runs. It is not part of the five configured roommates and makes no
     * claim about the real person behind the name.
     */
    private static final Profile SEAT_ONE=new Profile(1,"张仁祥","balanced_simulated_player","均衡型模拟玩家",
        "先看任务结果和票型，再结合发言判断，不急于下结论","重视可以核对的公开记录，也会留意语气和回避",
        "愿意当面追问，但被说服时会承认","信任需要靠行动积累，一次表现不足以定性",
        "口语化、简洁，常用短句","偶尔自嘲","容易在信息不足时摇摆","中等语速","中等",
        0.6,0.5,0.55,0.5,0.4,
        List.of("我先把账对一下","这个说法我记下了","别急着定性"),
        List.of("我先听听大家怎么看这支队伍。","票型和任务结果我还在对，暂时不下结论。",
            "这一轮的提名我有点疑虑，想听队长再解释一下。","我倾向先试一试，但要看接下来的结果。",
            "刚才的说法和之前的票型对不上，我想听听解释。"),
        Map.of("MERLIN","你知道两名邪恶玩家，但要像普通好人一样只用公开证据说话，避免被刺客认出",
            "PERCIVAL","你看到两名梅林候选，要通过他们的投票和发言分辨真假梅林，并在不暴露梅林的前提下帮助正义",
            "SERVANT","你没有身份情报，靠任务结果、票型和发言前后是否一致来找出邪恶玩家",
            "MORGANA","你要表现得像正义玩家，必要时让派西维尔误以为你是梅林，与刺客配合但不要明显互保",
            "ASSASSIN","你要隐藏邪恶身份，同时一直观察谁像梅林：谁总能避开坏人、谁的判断准得反常"));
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
