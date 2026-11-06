package avalon;
import java.util.*;

/** Independent persona configuration / role-overlay / offline-variation acceptance tests. */
public final class PersonaTests {
    private static int count=0;
    private static void ok(boolean condition,String reason){count++;if(!condition)throw new AssertionError(reason);}
    public static void main(String[] args){
        ok(RoommateProfiles.all().size()==5,"Five distinct roommate personas required");
        Set<String> codes=new HashSet<>(),styles=new HashSet<>(),voices=new HashSet<>();
        String[] names={"","","赵康","赵晨兴","秦鉴","乔孟龙","朱泰宇"};
        for(int seat=2;seat<=6;seat++){
            RoommateProfiles.Profile p=RoommateProfiles.get(seat);
            ok(p.seat()==seat,"Seat number");
            ok(p.name().equals(names[seat]),"Stable name/seat binding");
            ok(codes.add(p.code()),"No duplicate personality code");
            ok(styles.add(p.reasoningStyle()),"Distinct reasoning style");
            ok(voices.add(p.speechStyle()),"Distinct voice style");
            ok(p.fallbackLines().size()>=5,"Offline voice variety");
            ok(p.evidenceRigor()>=.50&&p.evidenceRigor()<=.95,"No superhuman/incompetent reasoning rigour");
            ok(p.risk()>=.20&&p.risk()<=.90,"Healthy range of decision risk");
            for(String role:List.of("MERLIN","PERCIVAL","MORGANA","ASSASSIN","SERVANT_1","SERVANT_2")){
                String tactic=p.roleStrategy(role);
                ok(tactic!=null&&tactic.length()>20,"No missing strategy: "+seat+" "+role);
                BotAgent agent=new BotAgent(seat,role,List.of(),seat*37L);
                ok(agent.persona().contains(tactic),"This role overlay must reach the model prompt");
                String spoken=agent.localFallback(1,List.of(),List.of());
                ok(!spoken.isBlank()&&spoken.length()<=160,"Offline persona sentence must be playable");
                ok(!spoken.contains("你知道邪恶席位")&&!spoken.contains("伪装梅林"),"Private strategy not leaked in fallback speech");
            }
        }
        ok(RoommateProfiles.get(3).evidenceRigor()>RoommateProfiles.get(5).evidenceRigor(),"Reasoning patterns are intentionally varied");
        ok(RoommateProfiles.get(5).risk()>RoommateProfiles.get(2).risk(),"Experimental vs cautious agents have distinct risks");
        ok(RoommateProfiles.get(6).agreeableness()>RoommateProfiles.get(4).agreeableness(),"Mediator vs interrogator relationship style");
        ok(RoommateProfiles.get(5).initiative()>RoommateProfiles.get(2).initiative(),"Initiative variation");
        System.out.println("PASS PersonaTests: "+count+" assertions; 5 voices × 6 roles, privacy and parameter differences");
    }
}
