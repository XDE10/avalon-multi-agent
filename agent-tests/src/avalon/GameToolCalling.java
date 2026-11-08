package avalon;

import java.util.*;

/**
 * A one-shot, strictly validated native function-call adapter.
 * Models submit only one phase-authorized action; Game alone validates and applies it.
 * Never exposes raw Game, private role table, filesystem, shell or unrestricted tools.
 */
final class GameToolCalling {
    private GameToolCalling() {}
    static final String PROPOSE="propose_team", REVIEW="review_team", VOTE="cast_vote",
        QUEST="submit_quest", ASSASSINATE="assassinate";

    static boolean supported(String name) {
        return Set.of(PROPOSE,REVIEW,VOTE,QUEST,ASSASSINATE).contains(name);
    }
    static String nameForAction(String action) {
        return switch(action) {
            case "propose" -> PROPOSE;
            case "review_proposal" -> REVIEW;
            case "vote" -> VOTE;
            case "mission", "sabotage" -> QUEST;
            case "assassinate" -> ASSASSINATE;
            default -> throw new IllegalArgumentException("Unsupported action: "+action);
        };
    }
    static String actionDirective(String name) {
        if(!supported(name))throw new IllegalArgumentException("Unsupported tool");
        return "本次行动必须通过请求中提供的唯一原生工具“"+name+"”提交。只调用该工具一次；不要用普通文本代替工具调用，也不要在普通文本中输出行动参数。";
    }
    static String retryDirective(String name,String constraint) {
        if(!supported(name))throw new IllegalArgumentException("Unsupported tool");
        StringBuilder prompt=new StringBuilder("上一次未能得到符合要求的原生工具调用。请再次调用唯一允许的工具“"+name+"”，且只调用一次。");
        if(constraint!=null && !constraint.isBlank())prompt.append(" 额外约束：").append(constraint.trim());
        return prompt.toString();
    }
    private static LinkedHashMap<String,Object> ordered(Object... entries) {
        if(entries.length%2!=0)throw new IllegalArgumentException("Key/value pairs required");
        LinkedHashMap<String,Object> result=new LinkedHashMap<>();
        for(int i=0;i<entries.length;i+=2)result.put((String)entries[i],entries[i+1]);
        return result;
    }
    private static Map<String,Object> parameters(String name) {
        if(!supported(name))throw new IllegalArgumentException("Unsupported tool");
        LinkedHashMap<String,Object> properties=new LinkedHashMap<>();
        ArrayList<String> required=new ArrayList<>();
        switch(name) {
            case PROPOSE,REVIEW -> {
                properties.put("team",ordered("type","array",
                    "items",ordered("type","integer","minimum",1,"maximum",6),
                    "minItems",2,"maxItems",4,"uniqueItems",true));
                required.add("team");
                if(REVIEW.equals(name))properties.put("reason",ordered("type","string","description","简短公开理由"));
            }
            case VOTE -> {properties.put("approve",ordered("type","boolean"));required.add("approve");}
            case QUEST -> {properties.put("fail",ordered("type","boolean"));required.add("fail");}
            case ASSASSINATE -> {
                properties.put("target",ordered("type","integer","minimum",1,"maximum",6));required.add("target");
            }
            default -> throw new IllegalArgumentException("Unsupported tool");
        }
        LinkedHashMap<String,Object> schema=ordered("type","object","properties",properties,
            "required",required,"additionalProperties",false);
        return schema;
    }
    private static String description(String name) {
        return switch(name) {
            case PROPOSE -> "队长选择任务队员。仅提交候选名单；Java 引擎负责人数和合法性校验。";
            case REVIEW -> "队长听取公开讨论后确认或修订候选队伍。";
            case VOTE -> "秘密投票支持或否决当前正式队伍。";
            case QUEST -> "秘密提交本人的任务圣杯。正义角色不能交失败卡。";
            case ASSASSINATE -> "刺客选择一名合法玩家作为刺杀目标。";
            default -> throw new IllegalArgumentException("Unsupported tool");
        };
    }
    static void attach(Map<String,Object> request,ModelGateway.ApiFamily family,String name) {
        Map<String,Object> schema=parameters(name);
        String desc=description(name);
        if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES) {
            request.put("tools",List.of(ordered("type","function","name",name,
                "description",desc,"parameters",schema,"strict",false)));
            request.put("tool_choice",ordered("type","function","name",name));
            request.put("parallel_tool_calls",false);
        } else if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES) {
            request.put("tools",List.of(ordered("name",name,"description",desc,"input_schema",schema)));
            request.put("tool_choice",ordered("type","tool","name",name,"disable_parallel_tool_use",true));
        } else {
            request.put("tools",List.of(ordered("type","function",
                "function",ordered("name",name,"description",desc,"parameters",schema))));
            request.put("tool_choice",ordered("type","function","function",ordered("name",name)));
            request.put("parallel_tool_calls",false);
        }
    }

    record Result(String json,String error) {
        boolean success(){return json!=null && error.isEmpty();}
    }
    private static Result error(String reason){return new Result(null,reason);}
    /**
     * A native response must contain exactly one tool call of the requested name.
     * Tool arguments are never executed here; they are returned as JSON to the
     * existing phase-specific validator and then to the authoritative Game engine.
     */
    static Result extract(Map<?,?> data,ModelGateway.ApiFamily family,String expectedName) {
        if(!supported(expectedName))return error("unsupported_tool");
        ArrayList<Map<?,?>> calls=new ArrayList<>();
        if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES) {
            if(!"completed".equals(data.get("status")))return error("invalid_response_status");
            if(data.get("output") instanceof List<?> output)for(Object part:output)
                if(part instanceof Map<?,?> p && "function_call".equals(p.get("type"))){
                    if(!"completed".equals(p.get("status")))return error("incomplete_function_call");
                    calls.add(p);
                }
        } else if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES) {
            if(!"tool_use".equals(data.get("stop_reason")))return error("invalid_stop_reason");
            if(data.get("content") instanceof List<?> content)for(Object part:content)
                if(part instanceof Map<?,?> p && "tool_use".equals(p.get("type")))calls.add(p);
        } else {
            if(data.get("choices") instanceof List<?> choices && choices.size()==1
                && choices.get(0) instanceof Map<?,?> choice && choice.get("message") instanceof Map<?,?> msg) {
                if(!"tool_calls".equals(choice.get("finish_reason")))return error("invalid_finish_reason");
                if(msg.get("tool_calls") instanceof List<?> tools){
                    // Reject malformed or extra invocations rather than silently ignoring
                    // non-map entries that could hide additional tool actions.
                    if(tools.size()!=1 || !(tools.get(0) instanceof Map<?,?>))
                        return error("multiple_or_malformed_tool_calls");
                    calls.add((Map<?,?>)tools.get(0));
                }
            }
        }
        if(calls.size()!=1)return error(calls.isEmpty()?"missing_tool_call":"multiple_tool_calls");
        Map<?,?> call=calls.get(0);
        String actual;
        Object raw;
        if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES) {
            actual=String.valueOf(call.get("name"));raw=call.get("arguments");
        } else if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES) {
            actual=String.valueOf(call.get("name"));raw=call.get("input");
        } else if(call.get("function") instanceof Map<?,?> function) {
            actual=String.valueOf(function.get("name"));raw=function.get("arguments");
        } else return error("invalid_tool_call");
        if(family==ModelGateway.ApiFamily.CHAT_COMPLETIONS && !"function".equals(call.get("type")))
            return error("invalid_tool_type");
        if(!expectedName.equals(actual))return error("tool_name_mismatch");
        Object args=raw;
        if(args instanceof String serialized){
            try{args=Json.parse(serialized);}catch(Exception e){return error("malformed_arguments");}
        }
        if(!(args instanceof Map<?,?> arguments))return error("malformed_arguments");
        if(!validArguments(expectedName,arguments))return error("invalid_tool_arguments");
        return new Result(Json.stringify(arguments),"");
    }
    static boolean validArguments(String name,Map<?,?> args) {
        if(!supported(name))return false;
        Set<String> keys= switch(name) {
            case PROPOSE -> Set.of("team");
            case REVIEW -> Set.of("team","reason");
            case VOTE -> Set.of("approve");
            case QUEST -> Set.of("fail");
            case ASSASSINATE -> Set.of("target");
            default -> Set.of();
        };
        for(Object key:args.keySet())if(!(key instanceof String s)||!keys.contains(s))return false;
        if(PROPOSE.equals(name)||REVIEW.equals(name)) {
            if(!(args.get("team") instanceof List<?> team) || team.size()<2 || team.size()>4)return false;
            HashSet<Integer> seats=new HashSet<>();
            for(Object value:team) {
                if(!(value instanceof Number n) || n instanceof Float || n instanceof Double ||
                    n.intValue()<1 || n.intValue()>6 || n.doubleValue()!=n.intValue() ||
                    !seats.add(n.intValue()))return false;
            }
            if(args.containsKey("reason") && !(args.get("reason") instanceof String))return false;
            return true;
        }
        if(VOTE.equals(name))return args.get("approve") instanceof Boolean;
        if(QUEST.equals(name))return args.get("fail") instanceof Boolean;
        if(ASSASSINATE.equals(name)) {
            Object v=args.get("target");
            return v instanceof Number n && !(v instanceof Float) && !(v instanceof Double)
                && n.intValue()>=1 && n.intValue()<=6 && n.doubleValue()==n.intValue();
        }
        return false;
    }
}
