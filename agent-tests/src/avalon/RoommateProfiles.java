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
                   List<String> catchphrases,List<String> fallbackLines,Map<String,String> roleStrategies,
                   String image,String tableHabits,String underPressure,List<String> sampleLines) {
        String roleStrategy(String role) {return ("SERVANT_1".equals(role)||"SERVANT_2".equals(role)) ? roleStrategies.get("SERVANT") : roleStrategies.getOrDefault(role,"");}
        /** Layer 2: identical for this seat in every game (no role, no live state). */
        String corePrompt() {
            StringBuilder b=new StringBuilder("【你的性格】你是").append(name).append("（").append(title).append("）。")
                .append(image)
                .append("\n- 想问题的方式：").append(reasoningStyle)
                .append("\n- 看重的证据：").append(evidencePreference)
                .append("\n- 争论时：").append(debateStyle)
                .append("\n- 信任别人：").append(trustStyle)
                .append("\n- 说话方式：").append(speechStyle)
                .append("\n- 幽默：").append(humor)
                .append("\n- 牌桌习惯：").append(tableHabits)
                .append("\n- 被怀疑时：").append(underPressure)
                .append("\n- 弱点：").append(weakness)
                .append("\n- 口头禅（偶尔用，别每句都用）：").append(String.join(" ",catchphrases));
            if(!sampleLines.isEmpty()){
                b.append("\n- 你平时说话的样子（只示范语气，不要照抄）：");
                for(String line:sampleLines)b.append("「").append(line).append("」");
            }
            b.append("\n你会犯错、会犹豫、会改主意，改主意时说一句为什么。指认别人时给个理由，哪怕理由不完全站得住。");
            return b.toString();
        }
        /** Layer 3 helper: role-specific play style for this game's secret role. */
        String rolePrompt(String role) {
            return "【以你的性格怎么演这个身份】"+roleStrategy(role);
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
    private static final Profile SEAT_ONE=new Profile(1,"张仁祥","balanced_simulated_player","普通玩家",
        "先看任务结果和票型，再听大家怎么说，判断偏中庸","上车记录、票型，也会留意谁说话躲躲闪闪",
        "有话直说，被说服了会承认","信任靠几轮表现慢慢攒",
        "口语、简短，常用“我觉得”“说实话”“先保一手”“有点怪”","偶尔吐槽两句","信息少的时候容易摇摆","中等","中等",
        0.6,0.5,0.55,0.5,0.4,
        List.of("说实话。","有点怪啊。","先保一手。","这车有点像送分车。","我先站个队。"),
        List.of("我先听听大家怎么看这车。","票型我还在对，先不下结论。",
            "这名单看着太像送分车了，队长你再解释两句。",
            "上轮都成功了，队里的我先当金水看，其他人再对对票。",
            "我先保一手刚才被怼的人，看这轮谁在浑水摸鱼。",
            "第5次强制提名了，这车再没底也得抬一手，不然直接判负。",
            "赛点局了兄弟们，容不得再试错了，这名单到底保不保得住？",
            "刚才那说法跟票型对不上啊。"),
        Map.of("MERLIN","你知道两名邪恶玩家，但要像普通好人一样只用公开证据说话，提醒大家别上送分车，避免被刺客认出",
            "PERCIVAL","你看到两名梅林候选，要通过他们的投票和发言分辨真假梅林，并在不暴露梅林的前提下帮助正义",
            "SERVANT","你没有身份情报，靠任务结果和票型找出邪恶玩家，敢于在赛点局抬一手放行好人队伍",
            "MORGANA","你要表现得像正义玩家，必要时让派西维尔误以为你是梅林，与刺客配合但不要明显互保",
            "ASSASSIN","你要隐藏邪恶身份，同时一直观察谁像梅林：谁总能避开坏人、谁的判断准得反常"),
        "一个普通的大学生玩家，玩得认真但不较真，输了也就笑笑。",
        "中间位置发言，跟着局势站队，高压决胜局会果断表态跟随信任的人",
        "先解释自己的票，解释不清就说“那你们下轮带我验”；赛点局会坚决拒绝送分车",
        List.of("说实话这名单带俩嫌疑人简直是送分车，我先投反对。",
            "上轮任务过了，先给队长发个金水，但这轮必须换人验验。",
            "大家先别急着踩死，只要队长理由说得通，我就抬一手放行。",
            "2比2最后一局了，别再犹豫了，这队我跟了！"));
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
                    strings(m,"catchphrases",3),strings(m,"fallbackLines",5),Map.copyOf(roles),
                    string(m,"image"),string(m,"tableHabits"),string(m,"underPressure"),strings(m,"sampleLines",2));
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
