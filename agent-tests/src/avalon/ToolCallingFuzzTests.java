package avalon;

import java.util.*;

/**
 * Deterministic property-style test for native tool protocols and action schemas.
 * No network, credentials, or LLM involved.
 */
public final class ToolCallingFuzzTests {
    private static long assertions=0;
    private static void check(boolean condition,String message){
        assertions++;
        if(!condition)throw new AssertionError(message);
    }
    private static Map<String,Object> obj(Object... pairs){
        LinkedHashMap<String,Object> m=new LinkedHashMap<>();
        for(int i=0;i<pairs.length;i+=2)m.put((String)pairs[i],pairs[i+1]);
        return m;
    }
    private static Map<String,Object> envelope(ModelGateway.ApiFamily family,String name,Object args){
        if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES)
            return obj("status","completed","output",List.of(obj("type","function_call","status","completed","name",name,
                "arguments",args instanceof String?args:Json.stringify(args))));
        if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES)
            return obj("stop_reason","tool_use","content",List.of(obj("type","tool_use","name",name,"input",args)));
        return obj("choices",List.of(obj("finish_reason","tool_calls","message",obj("tool_calls",
            List.of(obj("type","function","function",obj("name",name,
                "arguments",args instanceof String?args:Json.stringify(args))))))));
    }
    private static Map<String,Object> legal(String name,Random random){
        return switch(name){
            case GameToolCalling.PROPOSE,GameToolCalling.REVIEW -> {
                ArrayList<Integer> ids=new ArrayList<>(List.of(1,2,3,4,5,6));
                Collections.shuffle(ids,random);
                int size=2+random.nextInt(3);
                Map<String,Object> args=obj("team",new ArrayList<>(ids.subList(0,size)));
                if(name.equals(GameToolCalling.REVIEW) && random.nextBoolean())args.put("reason","基于公开记录");
                yield args;
            }
            case GameToolCalling.VOTE -> obj("approve",random.nextBoolean());
            case GameToolCalling.QUEST -> obj("fail",random.nextBoolean());
            case GameToolCalling.ASSASSINATE -> obj("target",1+random.nextInt(6));
            default -> throw new IllegalArgumentException("Unknown tool");
        };
    }
    private static Map<String,Object> invalid(String name,Map<String,Object> valid,Random random){
        Map<String,Object> bad=new LinkedHashMap<>(valid);
        switch(random.nextInt(4)){
            case 0 -> bad.put("administrator",true);
            case 1 -> {
                if(name.equals(GameToolCalling.PROPOSE)||name.equals(GameToolCalling.REVIEW))
                    bad.put("team",List.of(1,1));
                else if(name.equals(GameToolCalling.ASSASSINATE))bad.put("target",7);
                else bad.put(name.equals(GameToolCalling.VOTE)?"approve":"fail","true");
            }
            case 2 -> {
                if(name.equals(GameToolCalling.PROPOSE)||name.equals(GameToolCalling.REVIEW))
                    bad.put("team",List.of("1",2));
                else if(name.equals(GameToolCalling.ASSASSINATE))bad.put("target",1.2);
                else bad.put(name.equals(GameToolCalling.VOTE)?"approve":"fail",1);
            }
            case 3 -> {
                if(name.equals(GameToolCalling.PROPOSE)||name.equals(GameToolCalling.REVIEW))
                    bad.put("team",List.of(1,2,3,4,5));
                else if(name.equals(GameToolCalling.ASSASSINATE))bad.put("target",0);
                else bad.remove(name.equals(GameToolCalling.VOTE)?"approve":"fail");
            }
            default -> throw new AssertionError();
        }
        return bad;
    }
    public static void main(String[] arguments){
        int trials=arguments.length>0?Integer.parseInt(arguments[0]):1000;
        if(trials<1||trials>100000)throw new IllegalArgumentException("trials out of range");
        long seed=arguments.length>1?Long.parseLong(arguments[1]):20261107L;
        Random random=new Random(seed);
        String[] names={GameToolCalling.PROPOSE,GameToolCalling.REVIEW,GameToolCalling.VOTE,
            GameToolCalling.QUEST,GameToolCalling.ASSASSINATE};
        ModelGateway.ApiFamily[] families=ModelGateway.ApiFamily.values();
        for(int n=0;n<trials;n++){
            String name=names[n%names.length];
            ModelGateway.ApiFamily family=families[n%families.length];
            Map<String,Object> valid=legal(name,random);
            Map<String,Object> bad=invalid(name,valid,random);
            check(GameToolCalling.validArguments(name,valid),"legal rejected n="+n);
            check(!GameToolCalling.validArguments(name,bad),"invalid accepted n="+n);
            Map<String,Object> req=obj("model","mock");
            GameToolCalling.attach(req,family,name);
            check(req.containsKey("tools") && req.containsKey("tool_choice"),"missing forced choice n="+n);
            if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES)
                check(Boolean.TRUE.equals(((Map<?,?>)req.get("tool_choice")).get("disable_parallel_tool_use")),"parallel Anthropic tools enabled n="+n);
            else check(Boolean.FALSE.equals(req.get("parallel_tool_calls")),"parallel tools enabled n="+n);
            check(GameToolCalling.extract(envelope(family,name,valid),family,name).success(),
                "valid native tool rejected n="+n);
            check(!GameToolCalling.extract(envelope(family,name,bad),family,name).success(),
                "invalid native tool accepted n="+n);
            check(!GameToolCalling.extract(envelope(family,"execute_shell",valid),family,name).success(),
                "wrong name accepted n="+n);
            Map<String,Object> multi=envelope(family,name,valid);
            if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES){
                @SuppressWarnings("unchecked") List<Object> out=new ArrayList<>((List<?>)multi.get("output"));
                out.add(out.get(0));multi.put("output",out);
            }else if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES){
                @SuppressWarnings("unchecked") List<Object> out=new ArrayList<>((List<?>)multi.get("content"));
                out.add(out.get(0));multi.put("content",out);
            }else{
                @SuppressWarnings("unchecked") Map<String,Object> choice=(Map<String,Object>)((List<?>)multi.get("choices")).get(0);
                @SuppressWarnings("unchecked") Map<String,Object> msg=(Map<String,Object>)choice.get("message");
                @SuppressWarnings("unchecked") List<Object> out=new ArrayList<>((List<?>)msg.get("tool_calls"));
                out.add(out.get(0));msg.put("tool_calls",out);
            }
            check(!GameToolCalling.extract(multi,family,name).success(),"multi-call accepted n="+n);
        }
        System.out.printf(Locale.ROOT,"PASS: %d tool-calling fuzz trials, %d assertions, seed=%d, three API families%n",
            trials,assertions,seed);
    }
}
