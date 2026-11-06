package avalon;
import java.util.*;
public final class OpenCodeModelTests {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        Set<String> unique=new HashSet<>();
        for(int seat=2;seat<=6;seat++)unique.add(ModelGateway.defaultModel(seat));
        check(unique.size()==5,"All roommates need distinct model IDs");
        check(ModelGateway.family(ModelGateway.defaultModel(2))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"DeepSeek route");
        check(ModelGateway.family(ModelGateway.defaultModel(3))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"GLM route");
        check(ModelGateway.family(ModelGateway.defaultModel(4))==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES,"Qwen route");
        check(ModelGateway.family(ModelGateway.defaultModel(5))==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES,"MiniMax route");
        check(ModelGateway.family(ModelGateway.defaultModel(6))==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES,"Haiku route");
        System.out.println("PASS: five different models and correct API protocol routing");
    }
}
