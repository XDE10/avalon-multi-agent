package avalon;
import java.util.*;
public final class OpenCodeModelTests {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        Set<String> unique=new HashSet<>();
        for(int seat=1;seat<=6;seat++)unique.add(ModelGateway.defaultModel(seat));
        check(unique.size()==5,"Six seats use five model IDs; only DeepSeek is shared");
        check(ModelGateway.defaultModel(2).equals(ModelGateway.defaultModel(6)),"Seats 2 and 6 share DeepSeek");
        check(ModelGateway.defaultModel(4).equals("glm-5.3"),"Seat 4 uses paid GLM-5.3");
        check(ModelGateway.family(ModelGateway.defaultModel(2))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"DeepSeek route");
        check(ModelGateway.family(ModelGateway.defaultModel(3))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"GLM route");
        check(ModelGateway.family(ModelGateway.defaultModel(4))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"GLM-5.3 Chat Completions route");
        check(ModelGateway.family(ModelGateway.defaultModel(5))==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES,"MiniMax route");
        check(ModelGateway.family(ModelGateway.defaultModel(6))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"DeepSeek route");
        System.out.println("PASS: five different models and correct API protocol routing");
    }
}
