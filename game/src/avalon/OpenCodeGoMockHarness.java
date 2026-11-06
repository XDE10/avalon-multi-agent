package avalon;
import java.util.*;
public final class OpenCodeGoMockHarness {
    public static void main(String[] args){
        for(int seat=2;seat<=6;seat++){
            BotAgent agent=new BotAgent(seat,"SERVANT_1",List.of(),100+seat);
            if(!agent.modelGateway.enabled())throw new AssertionError("mock API key missing");
            String response=agent.speak(1,2,List.of(2,4),List.of("#1 张仁祥：你这队为什么带四号？"));
            if(!response.contains("讨论"))throw new AssertionError("no valid speech for seat " +seat+": "+response);
            boolean approved=agent.vote(List.of(2,4),1,1,1,List.of("1号真人发言：我不太信这队。"));
            if(approved)throw new AssertionError("valid negative vote not used: seat "+seat);
            System.out.println("PASS seat="+seat+" model="+agent.modelGateway.model+" api="+agent.modelGateway.family);
        }
    }
}
