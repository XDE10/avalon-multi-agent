package avalon;
import java.util.*;

public final class BotTests {
    private static void check(boolean val,String why){if(!val)throw new AssertionError(why);}
    public static void main(String[] args) {
        // Only own role and legally observable seat IDs must enter the model context.
        BotAgent merlin=new BotAgent(3,"MERLIN",List.of(4,6),17);
        check(merlin.knowledge.equals(List.of(4,6)),"Merlin observation");
        check(merlin.systemInfo().contains("#3"),"Own seat visible");
        check(!merlin.systemInfo().contains("莫甘娜#"),"No full role table");
        BotAgent servant=new BotAgent(4,"SERVANT_1",List.of(),28);
        check(servant.knowledge.isEmpty(),"Good servant has no intel");
        String speech=servant.speak(1,2,List.of(1,2),List.of("公投开始"));
        check(!speech.isBlank() && speech.length()<=SpeechGuard.SPEECH_MAX,"AI fallback or LLM result usable");
        servant.observeQuest(List.of(1,2),2);
        check(servant.suspicion.get(1)>0&&servant.suspicion.get(2)>0,"Public failed mission updates suspicion");
        check(servant.suspicion.get(3)==0,"Members outside quest unchanged");
        servant.observeQuest(List.of(1,2),0);
        check(servant.suspicion.get(1)==1,"Successful quest reduces suspicion");
        Object raw=Json.parse("{\"choices\":[{\"message\":{\"content\":\"你好\\n圆桌\"}}],\"count\":5}");
        check(raw instanceof Map<?,?>,"Parsed object");
        Object choices=((Map<?,?>)raw).get("choices");
        check(choices instanceof List<?>,"Parsed array");
        String text=(String)((Map<?,?>)((Map<?,?>)((List<?>)choices).get(0)).get("message")).get("content");
        check(text.equals("你好\n圆桌"),"Correct JSON string escaping");
        for(String invalid:List.of("{bad}","[1,]","{\"x\":1}garbage","\"unterminated")){
            boolean rejected=false;
            try{Json.parse(invalid);}catch(IllegalArgumentException ex){rejected=true;}
            check(rejected,"Reject malformed JSON: "+invalid);
        }
        System.out.println("PASS: bot memory and isolation design, model fallback, JSON parsing and malformed-input checks");
    }
}
