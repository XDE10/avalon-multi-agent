package avalon;
import java.util.*;
public final class OpenCodeModelTests {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        Set<String> unique=new HashSet<>();
        for(int seat=1;seat<=6;seat++)unique.add(ModelGateway.defaultModel(seat));
        check(unique.size()==5,"Only seats 2 and 6 should share one model ID");
        check(ModelGateway.defaultModel(2).equals(ModelGateway.defaultModel(6)),"Seats 2/6 share DeepSeek");
        check(ModelGateway.defaultModel(4).equals("mimo-v2.6-flash"),"Seat 4 uses paid MiMo Flash");
        check(GoPreflight.backup(4).isEmpty(),"Seat 4 must never silently downgrade to a free model");
        check(ModelGateway.defaultModel(6).equals("deepseek-v4.1-flash"),"Seat 6 uses same DeepSeek as seat 2");
        for(int seat=1;seat<=6;seat++)
            for(String alt:GoPreflight.backup(seat))
                check(!alt.contains("-code") && !alt.equals("longcat-2.0"),"No coding model or LongCat in fallback list");
        check(ModelGateway.family(ModelGateway.defaultModel(1))==ModelGateway.ApiFamily.OPENAI_RESPONSES,"GPT Go Responses route");
        check(ModelGateway.family(ModelGateway.defaultModel(2))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"DeepSeek route");
        check(ModelGateway.family(ModelGateway.defaultModel(3))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"GLM route");
        check(ModelGateway.family(ModelGateway.defaultModel(4))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"MiMo route");
        check(ModelGateway.family(ModelGateway.defaultModel(5))==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES,"MiniMax route");
        check(ModelGateway.family(ModelGateway.defaultModel(6))==ModelGateway.ApiFamily.CHAT_COMPLETIONS,"DeepSeek route at seat 6");
        System.out.println("PASS: six independent seats / five model IDs (DeepSeek shared by 2 and 6), no coding-model fallback");
    }
}
