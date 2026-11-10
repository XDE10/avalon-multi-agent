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

    /** Fixed registry order. Every action request sends all five definitions in exactly this
     * order so the serialized tool block is byte-identical across phases (prompt-cache friendly);
     * tool_choice alone decides which single tool the model may call. */
    static final List<String> REGISTRY=List.of(PROPOSE,REVIEW,VOTE,QUEST,ASSASSINATE);
    /** Optional, never-public scratchpad the agent writes for its own future turns. */
    static final String NOTE="private_note";
    static final int NOTE_MAX_CHARS=240;

    static boolean supported(String name) {
        return REGISTRY.contains(name);
    }
    private static boolean acceptsNote(String name){
        return PROPOSE.equals(name)||REVIEW.equals(name)||VOTE.equals(name)||QUEST.equals(name);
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
        return "本次行动必须通过原生工具“"+name+"”提交（请求中虽列出全部五个游戏工具，但本次只允许调用这一个）。只调用该工具一次；不要用普通文本代替工具调用，也不要在普通文本中输出行动参数。"
            +(acceptsNote(name)?"可选参数 "+NOTE+"：用一两句话写给未来的自己，记录你目前对其他玩家的判断、依据和待验证的疑点；它不会公开。":"");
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
        if(acceptsNote(name))properties.put(NOTE,ordered("type","string","maxLength",NOTE_MAX_CHARS,
            "description","可选。写给自己下一回合看的私人推理笔记，不会公开。"));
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
    /** The complete, fixed-order tool block for one API family. */
    static List<Map<String,Object>> registry(ModelGateway.ApiFamily family,boolean anthropicCacheBreakpoint) {
        ArrayList<Map<String,Object>> tools=new ArrayList<>();
        for(String tool:REGISTRY){
            Map<String,Object> schema=parameters(tool);
            String desc=description(tool);
            if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES)
                tools.add(ordered("type","function","name",tool,"description",desc,"parameters",schema,"strict",false));
            else if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES)
                tools.add(ordered("name",tool,"description",desc,"input_schema",schema));
            else
                tools.add(ordered("type","function","function",ordered("name",tool,"description",desc,"parameters",schema)));
        }
        if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES && anthropicCacheBreakpoint)
            tools.get(tools.size()-1).put("cache_control",ordered("type","ephemeral"));
        return List.copyOf(tools);
    }
    static void attach(Map<String,Object> request,ModelGateway.ApiFamily family,String name) {
        attach(request,family,name,false);
    }
    static void attach(Map<String,Object> request,ModelGateway.ApiFamily family,String name,boolean anthropicCacheBreakpoint) {
        if(!supported(name))throw new IllegalArgumentException("Unsupported tool");
        request.put("tools",registry(family,anthropicCacheBreakpoint));
        if(family==ModelGateway.ApiFamily.OPENAI_RESPONSES) {
            request.put("tool_choice",ordered("type","function","name",name));
            request.put("parallel_tool_calls",false);
        } else if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES) {
            request.put("tool_choice",ordered("type","tool","name",name,"disable_parallel_tool_use",true));
        } else {
            request.put("tool_choice",ordered("type","function","function",ordered("name",name)));
            request.put("parallel_tool_calls",false);
        }
    }

    /**
     * Speech requests carry the identical tool block with tool calls disabled. Providers render
     * tools before the system prompt, so without this a speech request and an action request
     * from the same seat share no cacheable prefix at all.
     */
    static void attachDisabled(Map<String,Object> request,ModelGateway.ApiFamily family,boolean anthropicCacheBreakpoint) {
        request.put("tools",registry(family,anthropicCacheBreakpoint));
        if(family==ModelGateway.ApiFamily.ANTHROPIC_MESSAGES)request.put("tool_choice",ordered("type","none"));
        else request.put("tool_choice","none");
    }

    /** Agent-authored private note, flattened and bounded; empty when absent. */
    static String note(Map<?,?> args) {
        if(args==null || !(args.get(NOTE) instanceof String raw))return "";
        String text=raw.replaceAll("[\\p{Cntrl}]+"," ").replaceAll("\\s{2,}"," ").strip();
        return text.length()>NOTE_MAX_CHARS?text.substring(0,NOTE_MAX_CHARS):text;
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
            case PROPOSE -> Set.of("team",NOTE);
            case REVIEW -> Set.of("team","reason",NOTE);
            case VOTE -> Set.of("approve",NOTE);
            case QUEST -> Set.of("fail",NOTE);
            case ASSASSINATE -> Set.of("target");
            default -> Set.of();
        };
        for(Object key:args.keySet())if(!(key instanceof String s)||!keys.contains(s))return false;
        if(args.containsKey(NOTE) && !(args.get(NOTE) instanceof String))return false;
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
