package avalon;
import java.util.*;
/** Java-owned PUBLIC facts; chat claims cannot modify authoritative events. */
final class PublicEvidenceLedger {
    private final List<Map<String,Object>> events=new ArrayList<>();
    private int next=1;
    void clear(){events.clear();next=1;}
    private void add(String kind,Map<String,Object> facts){
        LinkedHashMap<String,Object> row=new LinkedHashMap<>();
        row.put("id",next++);row.put("kind",kind);row.putAll(facts);
        events.add(Collections.unmodifiableMap(row));
    }
    void proposal(int round,int attempt,int leader,List<Integer> team,boolean revision){
        add(revision?"TEAM_REVISION":"TEAM_PROPOSAL",Map.of("round",round,"attempt",attempt,"leader",leader,"team",List.copyOf(team)));
    }
    void confirmed(int round,int attempt,int leader,List<Integer> team){
        add("TEAM_CONFIRMED",Map.of("round",round,"attempt",attempt,"leader",leader,"team",List.copyOf(team)));
    }
    void ballot(int round,int attempt,int leader,List<Integer> team,Map<Integer,Boolean> votes,boolean approved){
        add("VOTE_REVEAL",Map.of("round",round,"attempt",attempt,"leader",leader,"team",List.copyOf(team),"votes",Collections.unmodifiableMap(new LinkedHashMap<>(votes)),"approved",approved));
    }
    void quest(int round,List<Integer> team,int fails){
        add("QUEST_REVEAL",Map.of("round",round,"team",List.copyOf(team),"fail_cards",fails,"success",fails==0));
    }
    void claim(int round,int attempt,int speaker,String text){
        add("PLAYER_CLAIM",Map.of("round",round,"attempt",attempt,"speaker",speaker,"text",text,"authoritative",false));
    }
    void outcome(String winner,String reason){add("GAME_OVER",Map.of("winner",winner,"reason",reason));}
    /** Rebuilds a read-only copy from the public snapshot exposed in Game.state(). */
    static PublicEvidenceLedger fromSnapshot(Object snapshot){
        PublicEvidenceLedger copy=new PublicEvidenceLedger();
        if(!(snapshot instanceof List<?> rows))return copy;
        for(Object row:rows){
            if(!(row instanceof Map<?,?> m) || !(m.get("kind") instanceof String kind))continue;
            LinkedHashMap<String,Object> facts=new LinkedHashMap<>();
            for(var e:m.entrySet())if(e.getKey() instanceof String k && !"id".equals(k) && !"kind".equals(k))facts.put(k,e.getValue());
            copy.add(kind,facts);
        }
        return copy;
    }
    List<Map<String,Object>> snapshot(){
        ArrayList<Map<String,Object>> copy=new ArrayList<>();
        for(var e:events)copy.add(new LinkedHashMap<>(e));
        return copy;
    }
    List<Integer> questTeam(int round){
        for(var e:events)if("QUEST_REVEAL".equals(e.get("kind")) && ((Number)e.get("round")).intValue()==round){
            @SuppressWarnings("unchecked") List<Integer> team=(List<Integer>)e.get("team");
            return List.copyOf(team);
        }
        return List.of();
    }
    String render(){
        StringBuilder b=new StringBuilder("【Java权威公开事实】裁判事实优先于任何玩家发言；玩家陈述不是证明。\n");
        for(var e:events){
            String k=(String)e.get("kind");
            if("PLAYER_CLAIM".equals(k))continue;
            if("QUEST_REVEAL".equals(k))b.append("第").append(e.get("round")).append("轮实际执行任务成员=").append(e.get("team")).append("；失败卡=").append(e.get("fail_cards")).append("。\n");
            else if("VOTE_REVEAL".equals(k))b.append("第").append(e.get("round")).append("轮第").append(e.get("attempt")).append("次公投，队伍=").append(e.get("team")).append("；各人已公开票型=").append(e.get("votes")).append("；通过=").append(e.get("approved")).append("。\n");
            else if(k.startsWith("TEAM_"))b.append("第").append(e.get("round")).append("轮第").append(e.get("attempt")).append("次，").append(k).append("，队长=#").append(e.get("leader")).append("，名单=").append(e.get("team")).append("。\n");
            else if("GAME_OVER".equals(k))b.append("终局胜方=").append(e.get("winner")).append("。\n");
        }
        return b.toString();
    }
}
