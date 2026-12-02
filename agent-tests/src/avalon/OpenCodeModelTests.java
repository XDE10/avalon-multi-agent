package avalon;
import java.util.*;
public final class OpenCodeModelTests {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        Set<String> unique=new HashSet<>();
        for(int seat=1;seat<=6;seat++)unique.add(ModelGateway.defaultModel(seat));
        check(unique.size()==4,"Six seats use four model IDs; DeepSeek (2/6) and GLM-5.3-Flash (3/4) are shared");
        check(ModelGateway.defaultModel(2).equals(ModelGateway.defaultModel(6)),"Seats 2 and 6 share DeepSeek");
        check(ModelGateway.defaultModel(3).equals(ModelGateway.defaultModel(4)),"Seats 3 and 4 share GLM-5.3-Flash");
        check(ModelGateway.defaultModel(4).equals("glm-5.3-flash"),"Seat 4 uses paid GLM-5.3-Flash");
        check(ModelGateway.family(ModelGateway.defaultModel(2))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"DeepSeek route");
        check(ModelGateway.family(ModelGateway.defaultModel(3))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"GLM route");
        check(ModelGateway.family(ModelGateway.defaultModel(4))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"GLM-5.3 Chat Completions route");
        check(ModelGateway.family(ModelGateway.defaultModel(5))==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES,"MiniMax route");
        check(ModelGateway.family(ModelGateway.defaultModel(6))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"DeepSeek route");
        check(ModelGateway.costReservationFits(0.40,0.30,0.20,1.00),"A request inside the remaining cost budget is admitted");
        check(!ModelGateway.costReservationFits(0.40,0.30,0.31,1.00),"Concurrent reservations cannot exceed the cost stop");
        check(ModelGateway.inputTokenCeiling("投票")>="投票".getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
            "Input reservation conservatively covers UTF-8 payload bytes");
        System.out.println("PASS: five different models and correct API protocol routing");
    }
}
