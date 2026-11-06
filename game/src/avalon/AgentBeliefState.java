package avalon;
import java.util.*;
/** Each agent owns beliefs; interpretations are never published as facts. */
final class AgentBeliefState {
    private final int self;
    private final String role;
    private final List<Integer> privateKnowledge;
    private final double rigor;
    private final Map<Integer,Integer> suspicion=new LinkedHashMap<>();
    private final Map<Integer,ArrayDeque<String>> reasons=new LinkedHashMap<>();
    AgentBeliefState(int self,String role,List<Integer> knowledge){this(self,role,knowledge,.5);}
    AgentBeliefState(int self,String role,List<Integer> knowledge,double rigor){
        this.self=self;this.role=role;this.privateKnowledge=List.copyOf(knowledge);
        this.rigor=Math.max(0,Math.min(1,rigor));
        for(int i=1;i<=6;i++){suspicion.put(i,0);reasons.put(i,new ArrayDeque<>());}
    }
    Map<Integer,Integer> mutableScores(){return suspicion;}
    void quest(int round,List<Integer> team,int fails){
        for(int id:team)adjust(id,fails>0?(rigor>.68?3:rigor<.35?1:2):(rigor>.7?-2:-1),
            "第"+round+"轮任务"+(fails>0?"失败":"成功")+"，成员="+team+"；无法据此证明具体角色");
    }
    void publicVotes(int round,int attempt,Map<Integer,Boolean> votes,List<Integer> team,boolean approved){
        long risky=team.stream().filter(i->suspicion.getOrDefault(i,0)>=5).count();
        if(risky>=2)for(var e:votes.entrySet())if(e.getKey()!=self && e.getValue())
            adjust(e.getKey(),1,"第"+round+"轮第"+attempt+"次支持高风险队伍"+team);
    }
    private void adjust(int id,int diff,String reason){
        suspicion.put(id,Math.max(-6,Math.min(12,suspicion.getOrDefault(id,0)+diff)));
        ArrayDeque<String> log=reasons.get(id);log.addLast(reason);
        while(log.size()>4)log.removeFirst();
    }
    String digest(){
        StringBuilder b=new StringBuilder("【个人信念，非裁判事实】\n");
        for(int id=1;id<=6;id++)if(id!=self){
            b.append('#').append(id).append("：嫌疑分=").append(suspicion.get(id));
            if(!reasons.get(id).isEmpty())b.append("，依据=").append(reasons.get(id).peekLast());
            b.append("。\n");
        }
        if("MERLIN".equals(role))b.append("【仅自己合法掌握的邪恶目标】").append(privateKnowledge);
        if("PERCIVAL".equals(role))b.append("【仅自己合法掌握的梅林候选（无法区分）】").append(privateKnowledge);
        return b.toString();
    }
    Map<Integer,Integer> scoreSnapshot(){return Map.copyOf(suspicion);}
}
