package avalon;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Per-seat model router. Secrets are read ONLY from environment variables. */
final class ModelGateway {
    enum ApiFamily { CHAT_COMPLETIONS, ANTHROPIC_MESSAGES }
    private static final HttpClient HTTP=HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3)).build();
    static final String GO_CHAT="https://opencode.ai/inference/go/openai/v1/chat/completions";
    static final String GO_MESSAGES="https://opencode.ai/inference/go/anthropic/v1/messages";
    final String model;
    final String key;
    final String endpoint;
    final boolean go;
    final ApiFamily family;
    private final String session=UUID.randomUUID().toString();
    private final AtomicInteger calls=new AtomicInteger();
    private final int maxCalls;
    private final int timeout;

    static String defaultModel(int seat){
        return switch(seat){
            case 2 -> "deepseek-v4.1-flash";
            case 3 -> "glm-5.3-flash";
            case 4 -> "qwen3.8-flash";
            case 5 -> "minimax-m3";
            case 6 -> "claude-haiku-5-5";
            default -> throw new IllegalArgumentException("Only five AI seats are supported");
        };
    }
    static ApiFamily family(String model){
        if(model.startsWith("claude-") || model.startsWith("qwen") || model.equals("minimax-m3"))
            return ApiFamily.ANTHROPIC_MESSAGES;
        return ApiFamily.CHAT_COMPLETIONS;
    }
    static int boundedInt(String raw,int fallback,int min,int max){
        try{return Math.max(min,Math.min(max,Integer.parseInt(raw)));}catch(Exception ignored){return fallback;}
    }
    ModelGateway(int seat){
        String provider=System.getenv().getOrDefault("AVALON_PROVIDER", "glm").trim();
        go=provider.equalsIgnoreCase("opencode_go");
        if(go){
            key=System.getenv().getOrDefault("OPENCODE_GO_API_KEY", "");
            model=System.getenv().getOrDefault("AVALON_SEAT_"+seat+"_MODEL",defaultModel(seat));
            family=family(model);
            endpoint=family==ApiFamily.ANTHROPIC_MESSAGES
                ?System.getenv().getOrDefault("OPENCODE_GO_MESSAGES_ENDPOINT",GO_MESSAGES)
                :System.getenv().getOrDefault("OPENCODE_GO_CHAT_ENDPOINT",GO_CHAT);
        }else{
            key=System.getenv().getOrDefault("GLM_API_KEY", "");
            model=System.getenv().getOrDefault("GLM_MODEL", "glm-4-flash");
            endpoint=System.getenv().getOrDefault("GLM_ENDPOINT", "https://open.bigmodel.cn/api/paas/v4/chat/completions");
            family=ApiFamily.CHAT_COMPLETIONS;
        }
        maxCalls=boundedInt(System.getenv().getOrDefault("AVALON_AI_MAX_CALLS_PER_AGENT", "60"),60,1,500);
        timeout=boundedInt(System.getenv().getOrDefault("AVALON_AI_TIMEOUT_SECONDS", "15"),15,5,45);
    }
    boolean enabled(){return !key.isBlank();}
    String complete(String system,String user,double temperature,int maxTokens){
        if(!enabled() || calls.incrementAndGet()>maxCalls)return null;
        try{
            final String payload;
            if(family==ApiFamily.ANTHROPIC_MESSAGES){
                payload=Json.stringify(Map.of("model",model,"system",system,"messages",List.of(Map.of("role","user","content",user)),
                    "temperature",temperature,"max_tokens",maxTokens));
            }else{
                payload=Json.stringify(Map.of("model",model,"messages",List.of(Map.of("role","system","content",system),Map.of("role","user","content",user)),
                    "temperature",temperature,"max_tokens",maxTokens));
            }
            HttpRequest.Builder builder=HttpRequest.newBuilder(URI.create(endpoint))
                .header("Authorization","Bearer "+key)
                .header("Content-Type","application/json")
                .timeout(Duration.ofSeconds(timeout))
                .POST(HttpRequest.BodyPublishers.ofString(payload));
            if(go)builder.header("User-Agent","avalon-singleplayer/1.0")
                         .header("x-opencode-session",session);
            HttpResponse<String> response=HTTP.send(builder.build(),HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()!=200)return null;
            Object parsed=Json.parse(response.body());
            if(!(parsed instanceof Map<?,?> data))return null;
            if(family==ApiFamily.ANTHROPIC_MESSAGES){
                Object blocks=data.get("content");
                if(!(blocks instanceof List<?> list))return null;
                StringBuilder text=new StringBuilder();
                for(Object o:list)if(o instanceof Map<?,?> block && "text".equals(block.get("type")) && block.get("text") instanceof String s)
                    text.append(s);
                return text.isEmpty()?null:text.toString();
            }
            Object choices=data.get("choices");
            if(!(choices instanceof List<?> list)||list.isEmpty()||!(list.get(0) instanceof Map<?,?> ch))return null;
            if(!(ch.get("message") instanceof Map<?,?> msg))return null;
            return msg.get("content") instanceof String content?content:null;
        }catch(Exception ignored){return null;}
    }
}
