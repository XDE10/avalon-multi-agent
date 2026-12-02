package avalon;
import java.util.*;

/** Exercises decision adoption through the local GLM tool fixture. */
public final class LLMDecisionTests {
    private static void check(boolean yes,String msg){if(!yes)throw new AssertionError(msg);}
    private static void checkProviderOutcome(BotAgent agent,boolean invalid){
        String outcome=agent.modelGateway.lastOutcome;
        check(invalid?outcome.startsWith("tool_"):outcome.equals("success"),"Unexpected tool outcome: "+outcome);
    }
    public static void main(String[] args){
        boolean invalid=args.length>0 && args[0].equals("invalid");
        check(System.getenv("GLM_API_KEY")!=null,"Fake API key must be provided");
        BotAgent agent=new BotAgent(2,"ASSASSIN",List.of(3),19);
        List<Integer> team=agent.propose(2,1,List.of(1,2,3,4,5,6),List.of("队长轮到2号"));
        checkProviderOutcome(agent,invalid);
        check(team.size()==2 && new HashSet<>(team).size()==2,"Any model team must be validated");
        if(!invalid) check(team.equals(List.of(2,6)),"Valid LLM team was not used");
        boolean vote=agent.vote(List.of(2,6),1,1,List.of("已提名2和6"));
        checkProviderOutcome(agent,invalid);
        if(!invalid) check(!vote,"Valid LLM negative vote was not used");
        boolean fail=agent.sabotage(1,List.of("任务开始"));
        checkProviderOutcome(agent,invalid);
        if(!invalid) check(fail,"Valid LLM fail-card decision was not used");
        int target=agent.assassinate(List.of(1,4,5,6),List.of("三次成功任务后"));
        checkProviderOutcome(agent,invalid);
        check(List.of(1,4,5,6).contains(target),"Invalid assassination target accepted");
        if(!invalid) check(target==4,"Valid LLM assassination target not used");
        BotAgent servant=new BotAgent(4,"SERVANT_1",List.of(),1);
        check(!servant.sabotage(1,List.of()),"Good agent cannot submit fail even if fake LLM wants it");
        System.out.println("PASS: " +(invalid?"invalid structured actions rejected/fallback":"valid structured LLM actions adopted")+"; no authority bypass");
    }
}
