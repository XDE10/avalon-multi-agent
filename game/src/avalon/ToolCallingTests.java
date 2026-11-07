package avalon;

import java.util.*;

/** Offline-native-tool protocol and authorization regression tests. No provider key required. */
public final class ToolCallingTests {
    private static int checks;
    private static void check(boolean condition,String why) {
        checks++;
        if(!condition)throw new AssertionError(why);
    }
    private static Map<String,Object> obj(Object... values) {
        LinkedHashMap<String,Object> m=new LinkedHashMap<>();
        for(int i=0;i<values.length;i+=2)m.put((String)values[i],values[i+1]);
        return m;
    }
    private static Map<String,Object> response(String name,Object raw,ModelGateway.ApiFamily family) {
        if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES)
            return obj("status","completed","output",new ArrayList<>(List.of(obj("type","function_call","status","completed","name",name,"arguments",raw,"call_id","call_123"))));
        if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES)
            return obj("stop_reason","tool_use","content",new ArrayList<>(List.of(obj("type","tool_use","name",name,"input",raw,"id","toolu_123"))));
        return obj("choices",List.of(obj("finish_reason","tool_calls","message",obj("tool_calls",new ArrayList<>(List.of(
            obj("type","function","function",obj("name",name,"arguments",raw))))))));
    }
    public static void main(String[] ignored) {
        String[] names={GameToolCalling.PROPOSE,GameToolCalling.REVIEW,GameToolCalling.VOTE,
            GameToolCalling.QUEST,GameToolCalling.ASSASSINATE};
        String[] actions={"propose","review_proposal","vote","mission","assassinate"};
        Object[] valid={obj("team",List.of(1,2,4)),obj("team",List.of(1,3),"reason","根据公开讨论调整"),
            obj("approve",true),obj("fail",false),obj("target",4)};
        for(int i=0;i<names.length;i++) {
            final String name=names[i];
            check(name.equals(GameToolCalling.nameForAction(actions[i])),"action mapping");
            check(GameToolCalling.validArguments(name,(Map<?,?>)valid[i]),"valid args "+name);
            for(ModelGateway.ApiFamily f:ModelGateway.ApiFamily.values()){
                Map<String,Object> request=obj("model","fake-model");
                GameToolCalling.attach(request,f,name);
                check(request.containsKey("tools") && request.containsKey("tool_choice"),"tools included "+f);
                if(f==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES)
                    check(Boolean.TRUE.equals(((Map<?,?>)request.get("tool_choice")).get("disable_parallel_tool_use")),"Anthropic parallel tool use disabled");
                else check(Boolean.FALSE.equals(request.get("parallel_tool_calls")),"parallel tool calls disabled");
                Object raw=f==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES?valid[i]:Json.stringify(valid[i]);
                GameToolCalling.Result result=GameToolCalling.extract(response(name,raw,f),f,name);
                check(result.success(), "native tool decoding "+f+" "+name+" "+result.error());
                check(Json.parse(result.json()) instanceof Map<?,?>,"valid json");
                check(!GameToolCalling.extract(response("unapproved_tool",raw,f),f,name).success(),"wrong tool denied");
                check(!GameToolCalling.extract(Map.of(),f,name).success(),"empty tool denied");
                Map<String,Object> wrongTerminal=response(name,raw,f);
                if(f==ModelGateway.ApiFamily.OPENAI_RESPONSES){
                    wrongTerminal.put("status","incomplete");
                }else if(f==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES){
                    wrongTerminal.put("stop_reason","end_turn");
                }else{
                    @SuppressWarnings("unchecked") Map<String,Object> choice=(Map<String,Object>)((List<?>)wrongTerminal.get("choices")).get(0);
                    choice.put("finish_reason","stop");
                }
                check(!GameToolCalling.extract(wrongTerminal,f,name).success(),"non-tool terminal reason denied "+f);
            }
        }
        Map<String,Object> incompleteCall=response(GameToolCalling.VOTE,"{\\"approve\\":true}",ModelGateway.ApiFamily.OPENAI_RESPONSES);
        @SuppressWarnings("unchecked") List<Object> incompleteOutput=(List<Object>)incompleteCall.get("output");
        @SuppressWarnings("unchecked") Map<String,Object> incompleteItem=(Map<String,Object>)incompleteOutput.get(0);
        incompleteItem.put("status","incomplete");
        check(!GameToolCalling.extract(incompleteCall,ModelGateway.ApiFamily.OPENAI_RESPONSES,GameToolCalling.VOTE).success(),"incomplete Responses function call denied");
        check(GameToolCalling.nameForAction("sabotage").equals(GameToolCalling.QUEST),"sabotage mapping");
        check(!GameToolCalling.validArguments(GameToolCalling.PROPOSE,obj("team",List.of(1,1))),"duplicate team denied");
        check(!GameToolCalling.validArguments(GameToolCalling.PROPOSE,obj("team",List.of(1,2,7))),"out of range denied");
        check(!GameToolCalling.validArguments(GameToolCalling.PROPOSE,obj("team",List.of("1",2))),"string seat denied");
        check(!GameToolCalling.validArguments(GameToolCalling.PROPOSE,obj("team",List.of(1.2,2))),"fractional seat denied");
        check(!GameToolCalling.validArguments(GameToolCalling.VOTE,obj("approve","true")),"string vote denied");
        check(!GameToolCalling.validArguments(GameToolCalling.VOTE,obj("approve",true,"privateRole","MERLIN")),"extra field denied");
        check(!GameToolCalling.validArguments(GameToolCalling.QUEST,obj("fail",false,"secret",1)),"hidden field denied");
        check(!GameToolCalling.validArguments(GameToolCalling.ASSASSINATE,obj("target",0)),"bad target denied");
        check(!GameToolCalling.validArguments(GameToolCalling.REVIEW,obj("team",List.of(1,2),"reason",42)),"bad reason denied");
        check(!GameToolCalling.validArguments(GameToolCalling.REVIEW,obj("team",List.of(1,2),"command","rm -rf /")),"shell denied");
        check(ModelGateway.failoverEligible("tool_missing_tool_call"),"native tool omission triggers provider failover");
        check(ModelGateway.failoverEligible("tool_name_mismatch"),"wrong native tool triggers provider failover");
        check(ModelGateway.failoverEligible("tool_invalid_tool_arguments"),"invalid native arguments trigger provider failover");
        check(ModelGateway.failoverEligible("http_503"),"provider unavailable triggers provider failover");
        check(!ModelGateway.failoverEligible("http_401"),"authentication failure does not trigger provider failover");
        String directive=GameToolCalling.actionDirective(GameToolCalling.VOTE);
        check(directive.contains(GameToolCalling.VOTE) && directive.contains("原生工具"),"action prompt names the exact native tool");
        check(GameToolCalling.retryDirective(GameToolCalling.VOTE,"approve must be boolean").contains(GameToolCalling.VOTE),
            "retry prompt preserves the exact native tool");
        for(ModelGateway.ApiFamily f:ModelGateway.ApiFamily.values()) {
            Object raw=f==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES?obj("approve",true):"{\"approve\":true}";
            Map<String,Object> duplicate=response(GameToolCalling.VOTE,raw,f);
            if(f==ModelGateway.ApiFamily.OPENAI_RESPONSES) {
                @SuppressWarnings("unchecked") List<Object> output=(List<Object>)duplicate.get("output");
                output.add(obj("type","function_call","name",GameToolCalling.VOTE,"arguments",raw));
            } else if(f==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES) {
                @SuppressWarnings("unchecked") List<Object> output=(List<Object>)duplicate.get("content");
                output.add(obj("type","tool_use","name",GameToolCalling.VOTE,"input",raw));
            } else {
                @SuppressWarnings("unchecked") Map<String,Object> msg=(Map<String,Object>)((Map<?,?>)((List<?>)duplicate.get("choices")).get(0)).get("message");
                @SuppressWarnings("unchecked") List<Object> calls=(List<Object>)msg.get("tool_calls");
                calls.add(obj("type","function","function",obj("name",GameToolCalling.VOTE,"arguments",raw)));
            }
            check(!GameToolCalling.extract(duplicate,f,GameToolCalling.VOTE).success(),"multiple calls denied");
        }
        Map<String,Object> corrupt=response(GameToolCalling.VOTE,Json.stringify(Map.of("approve",true)),ModelGateway.ApiFamily.CHAT_COMPLETIONS);
        @SuppressWarnings("unchecked") Map<String,Object> corruptMsg=(Map<String,Object>)((Map<?,?>)((List<?>)corrupt.get("choices")).get(0)).get("message");
        @SuppressWarnings("unchecked") List<Object> corruptCalls=(List<Object>)corruptMsg.get("tool_calls");
        corruptCalls.add("unexpected_non_object");
        check(!GameToolCalling.extract(corrupt,ModelGateway.ApiFamily.CHAT_COMPLETIONS,
            GameToolCalling.VOTE).success(),"malformed extra call denied");
        check(!GameToolCalling.extract(response(GameToolCalling.VOTE,"{\"approve\":true",ModelGateway.ApiFamily.CHAT_COMPLETIONS),
             ModelGateway.ApiFamily.CHAT_COMPLETIONS,GameToolCalling.VOTE).success(),"malformed JSON denied");
        check(!GameToolCalling.extract(response(GameToolCalling.VOTE,"{\"approve\":true,\"approve\":false}",
            ModelGateway.ApiFamily.CHAT_COMPLETIONS),ModelGateway.ApiFamily.CHAT_COMPLETIONS,
            GameToolCalling.VOTE).success(),"duplicate JSON arguments denied");
        Map<String,Object> wrongType=response(GameToolCalling.VOTE,"{\"approve\":true}",ModelGateway.ApiFamily.CHAT_COMPLETIONS);
        @SuppressWarnings("unchecked") Map<String,Object> typeMessage=(Map<String,Object>)((Map<?,?>)((List<?>)wrongType.get("choices")).get(0)).get("message");
        @SuppressWarnings("unchecked") Map<String,Object> typeCall=(Map<String,Object>)((List<?>)typeMessage.get("tool_calls")).get(0);
        typeCall.put("type","shell");
        check(!GameToolCalling.extract(wrongType,ModelGateway.ApiFamily.CHAT_COMPLETIONS,
            GameToolCalling.VOTE).success(),"non-function tool type denied");
        try {GameToolCalling.nameForAction("read_file");throw new AssertionError("unknown tool allowed");}
        catch(IllegalArgumentException correct){checks++;}
        System.out.println("ToolCallingTests PASS assertions="+checks);
    }
}
