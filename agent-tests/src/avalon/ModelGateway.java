package avalon;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Five independent roommates + one model-driven human stand-in. No secret is written to a file. */
final class ModelGateway {
    enum ApiFamily { CHAT_COMPLETIONS, ANTHROPIC_MESSAGES, OPENAI_RESPONSES }
    private static final HttpClient HTTP=HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(8))
        .build();
    static final String GO_CHAT="https://opencode.ai/inference/go/openai/v1/chat/completions";
    static final String GO_MESSAGES="https://opencode.ai/inference/go/anthropic/v1/messages";
    static final String GO_RESPONSES="https://opencode.ai/inference/go/openai/v1/responses";
    private static final AtomicInteger GLOBAL_HTTP_REQUESTS=new AtomicInteger();
    // One monotonic, end-to-end deadline per logical action; never reset for retries.
    private static final ThreadLocal<Long> ACTION_DEADLINE=new ThreadLocal<>();
    private static final Object COST_LOCK=new Object();
    private static double observedCostUsd=0.0;
    private static final Set<String> UNKNOWN_USAGE_PROVIDERS=ConcurrentHashMap.newKeySet();
    private static final Set<String> OPEN_PROVIDER_CIRCUITS=ConcurrentHashMap.newKeySet();
    private static boolean costWarned=false;
    static long decisionBudgetMillis(){
        String raw=System.getenv("AVALON_AI_DECISION_TIMEOUT_SECONDS");
        if(raw==null||raw.isBlank())raw=System.getenv().getOrDefault("AVALON_AI_FUTURE_TIMEOUT_SECONDS","110");
        return boundedInt(raw,110,10,240)*1000L;
    }
    static long remainingMillis(long deadlineNanos){
        return Math.max(0L,java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadlineNanos-System.nanoTime()));
    }
    static <T> T withinDeadline(long deadlineNanos,java.util.function.Supplier<T> action){
        Long previous=ACTION_DEADLINE.get();ACTION_DEADLINE.set(deadlineNanos);
        try{return action.get();}
        finally{if(previous==null)ACTION_DEADLINE.remove();else ACTION_DEADLINE.set(previous);}
    }
    private static double envUsd(String key){
        try{return Math.max(0,Double.parseDouble(System.getenv().getOrDefault(key,"0")));}
        catch(Exception e){return 0;}
    }
    private static double[] rates(String model,String providerId){
        if("juflow".equals(providerId)){
            double input=envUsd("JUFLOW_INPUT_USD_PER_MILLION");
            double output=envUsd("JUFLOW_OUTPUT_USD_PER_MILLION");
            return input>0 && output>0?new double[]{input,output}:null;
        }
        return switch(model){
            case "gpt-6-luna","claude-haiku-5-5" -> new double[]{0.10,0.50};
            case "deepseek-v4.1-flash","minimax-m3" -> new double[]{0.30,1.20};
            case "glm-5.3-flash" -> new double[]{0.15,0.50};
            case "mimo-v2.6-flash" -> new double[]{0.14,0.28};
            case "mimo-v2.6-flash-free","beam-free" -> new double[]{0.0,0.0};
            default -> null;
        };
    }
    static boolean shouldBlockForCost(boolean preflight,boolean usageIncomplete,double observedUsd,double thresholdUsd){
        // A preflight is a bounded set of tiny connectivity probes. Continue probing
        // other configured seats after one provider returns unknown usage, but never
        // start live games while usage remains unknown. Known spend still stops probes.
        return thresholdUsd>0 && (observedUsd>=thresholdUsd || (usageIncomplete && !preflight));
    }
    static boolean costGuardEnabled(){return envUsd("AVALON_AUDIT_COST_STOP_USD")>0;}
    static boolean juflowCostRatesConfigured(){
        return envUsd("JUFLOW_INPUT_USD_PER_MILLION")>0 && envUsd("JUFLOW_OUTPUT_USD_PER_MILLION")>0;
    }
    static boolean hasUnknownUsage(){return !UNKNOWN_USAGE_PROVIDERS.isEmpty();}
    private boolean costStopReached(String providerId){
        double threshold=envUsd("AVALON_AUDIT_COST_STOP_USD");
        synchronized(COST_LOCK){
            return threshold>0 && (observedCostUsd>=threshold ||
                (!preflightMode && UNKNOWN_USAGE_PROVIDERS.contains(providerId)));
        }
    }
    private static void accountAttempt(ProviderConfig provider,Attempt attempt){
        double[] price=rates(provider.model,provider.id);
        boolean warn=false;
        double amount;
        synchronized(COST_LOCK){
            if(!attempt.usageKnown || price==null){UNKNOWN_USAGE_PROVIDERS.add(provider.id);}
            else observedCostUsd+=(attempt.inTokens*price[0]+attempt.outTokens*price[1])/1_000_000.0;
            amount=observedCostUsd;
            double warning=envUsd("AVALON_AUDIT_COST_WARN_USD");
            if(warning>0 && amount>=warning && !costWarned){costWarned=true;warn=true;}
        }
        if(warn)AuditLog.record(Map.of("kind","cost_budget_warning","model",provider.model,"provider",provider.id,
            "estimated_cost_lower_bound_usd",amount,"threshold_usd",envUsd("AVALON_AUDIT_COST_WARN_USD"),
            "message","Nominal estimate based only on provider-reported usage; actual billing may differ"));
    }

    private static final class ProviderConfig {
        final String id,key,model,endpoint,session;
        final boolean go;
        ProviderConfig(String id,String key,String model,String endpoint,boolean go,String session){
            this.id=id;this.key=key;this.model=model;this.endpoint=endpoint;this.go=go;this.session=session;
        }
        String endpointFor(ApiFamily route){
            if(!go)return endpoint;
            return goEndpoint(route);
        }
    }
    private static String juflowChatEndpoint(){
        String base=System.getenv().getOrDefault("JUFLOW_BASE_URL","https://juflowai.com/v1").trim();
        while(base.endsWith("/"))base=base.substring(0,base.length()-1);
        return base+"/chat/completions";
    }
    private static boolean validJuflowEndpoint(String url){
        try{
            URI uri=URI.create(url);
            if(!"https".equalsIgnoreCase(uri.getScheme()))return "1".equals(System.getenv("AVALON_ALLOW_TEST_ENDPOINT"))
                && ("http".equalsIgnoreCase(uri.getScheme())||"https".equalsIgnoreCase(uri.getScheme()))
                && ("127.0.0.1".equalsIgnoreCase(uri.getHost())||"localhost".equalsIgnoreCase(uri.getHost()));
            return "juflowai.com".equalsIgnoreCase(uri.getHost());
        }catch(Exception ignored){return false;}
    }
    private static String circuitKey(String providerId,String model){return providerId+":"+model.toLowerCase(Locale.ROOT);}
    private static boolean failoverEligible(String outcome){
        return "timeout".equals(outcome)||"io_error".equals(outcome)||"dns_failure".equals(outcome)
            ||"http_408".equals(outcome)||"http_429".equals(outcome)||"http_500".equals(outcome)
            ||"http_502".equals(outcome)||"http_503".equals(outcome)||"http_504".equals(outcome)
            ||"http_524".equals(outcome);
    }
    private static final Pattern THINK_CLOSED=Pattern.compile("(?is)<think>.*?</think>");
    private static final Pattern ACTION_JSON_KEY=Pattern.compile("\"(?:team|approve|fail|target)\"\\s*:");

    final int seat;
    final String model;
    final String key;
    final String endpoint;
    final boolean go;
    final boolean preflightMode;
    final ApiFamily family;
    private final ProviderConfig primaryProvider;
    private final ProviderConfig juflowFallbackProvider;
    private volatile ApiFamily preferredFamily;
    volatile String lastOutcome="not_called";
    volatile String activeProviderId="opencode_go";
    volatile String activeModel="";
    volatile boolean lastUsageComplete=false;
    private final String session="ses_"+UUID.randomUUID().toString().replace("-","");
    private final AtomicInteger calls=new AtomicInteger();
    private final int maxCalls;
    private final int timeout;

    static String defaultModel(int seat){
        return switch(seat){
            case 1 -> "gpt-6-luna";
            case 2 -> "deepseek-v4.1-flash";
            case 3 -> "glm-5.3-flash";
            case 4 -> "mimo-v2.6-flash-free";
            case 5 -> "minimax-m3";
            case 6 -> "deepseek-v4.1-flash";
            default -> throw new IllegalArgumentException("Only seats 1..6 are supported");
        };
    }
    static ApiFamily family(String model){
        if(model.startsWith("gpt-") || model.startsWith("grok-"))return ApiFamily.OPENAI_RESPONSES;
        if(model.startsWith("claude-") || model.startsWith("qwen") || model.equals("minimax-m3"))
            return ApiFamily.ANTHROPIC_MESSAGES;
        return ApiFamily.CHAT_COMPLETIONS;
    }
    static int boundedInt(String raw,int fallback,int min,int max){
        try{return Math.max(min,Math.min(max,Integer.parseInt(raw.trim())));}catch(Exception ignored){return fallback;}
    }
    static int configuredTimeoutSeconds(){
        return boundedInt(System.getenv().getOrDefault("AVALON_AI_TIMEOUT_SECONDS","22"),22,5,60);
    }
    ModelGateway(int seat){this(seat,null);}
    ModelGateway(int seat,String preflightCandidate){
        this.seat=seat;
        this.preflightMode=preflightCandidate!=null;
        go="opencode_go".equalsIgnoreCase(System.getenv().getOrDefault("AVALON_PROVIDER","glm").trim());
        if(go){
            key=System.getenv().getOrDefault("OPENCODE_GO_API_KEY","");
            model=preflightCandidate==null?System.getenv().getOrDefault("AVALON_SEAT_"+seat+"_MODEL",defaultModel(seat)):preflightCandidate;
            family=family(model);
            endpoint=goEndpoint(family);
        }else{
            key=System.getenv().getOrDefault("GLM_API_KEY","");
            model=System.getenv().getOrDefault("GLM_MODEL","glm-4-flash");
            family=ApiFamily.CHAT_COMPLETIONS;
            endpoint=System.getenv().getOrDefault("GLM_ENDPOINT","https://open.bigmodel.cn/api/paas/v4/chat/completions");
        }
        preferredFamily=family;
        primaryProvider=new ProviderConfig(go?"opencode_go":"glm",key,model,endpoint,go,session);
        activeProviderId=primaryProvider.id;activeModel=primaryProvider.model;
        String fallbackKey=System.getenv().getOrDefault("JUFLOW_API_KEY","");
        boolean fallbackRequested="1".equals(System.getenv().getOrDefault("AVALON_DEEPSEEK_FALLBACK_ENABLED","0"));
        if(fallbackRequested && fallbackKey.isBlank() && (seat==2||seat==6)){
            System.err.println("WARNING: DeepSeek Juflow fallback is enabled but JUFLOW_API_KEY is missing.");
        }
        if(fallbackRequested && !fallbackKey.isBlank() && go && (seat==2||seat==6)
            && model.toLowerCase(Locale.ROOT).contains("deepseek")){
            String fbModel=System.getenv().getOrDefault("JUFLOW_DEEPSEEK_MODEL","DeepSeek-V4.1-flash").trim();
            String fbEndpoint=juflowChatEndpoint();
            if(!validJuflowEndpoint(fbEndpoint) && !"1".equals(System.getenv("AVALON_ALLOW_TEST_ENDPOINT"))){
                System.err.println("ERROR: JUFLOW_BASE_URL must use https://juflowai.com/v1");
                juflowFallbackProvider=null;
            }else juflowFallbackProvider=new ProviderConfig("juflow",fallbackKey,fbModel,fbEndpoint,false,session+"-juflow");
        }else juflowFallbackProvider=null;
        maxCalls=boundedInt(System.getenv().getOrDefault("AVALON_AI_MAX_CALLS_PER_AGENT","80"),80,1,600);
        int baseTimeout=configuredTimeoutSeconds();
        // Give slower flash/reasoning endpoints (like MiMo and DeepSeek) extra headroom in live games
        if(!preflightMode && baseTimeout>=15 && (model.startsWith("mimo-") || model.startsWith("deepseek-"))){
            timeout=Math.min(45,baseTimeout+5);
        }else{
            timeout=baseTimeout;
        }
    }
    private static String goEndpoint(ApiFamily f){
        return switch(f){
            case CHAT_COMPLETIONS -> System.getenv().getOrDefault("OPENCODE_GO_CHAT_ENDPOINT",GO_CHAT);
            case ANTHROPIC_MESSAGES -> System.getenv().getOrDefault("OPENCODE_GO_MESSAGES_ENDPOINT",GO_MESSAGES);
            case OPENAI_RESPONSES -> System.getenv().getOrDefault("OPENCODE_GO_RESPONSES_ENDPOINT",GO_RESPONSES);
        };
    }
    boolean enabled(){return !key.isBlank();}
    boolean fallbackEnabled(){return juflowFallbackProvider!=null;}
    boolean fallbackRequested(){return "1".equals(System.getenv().getOrDefault("AVALON_DEEPSEEK_FALLBACK_ENABLED","0"))
        && (seat==2||seat==6) && go && model.toLowerCase(Locale.ROOT).contains("deepseek");}
    boolean fallbackKeyPresent(){return !System.getenv().getOrDefault("JUFLOW_API_KEY","").isBlank();}
    boolean fallbackCostRatesConfigured(){return envUsd("JUFLOW_INPUT_USD_PER_MILLION")>0 && envUsd("JUFLOW_OUTPUT_USD_PER_MILLION")>0;}
    boolean officialEndpoint(){return official(endpoint);}
    static boolean official(String url){
        try{
            URI uri=URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                && ("opencode.ai".equalsIgnoreCase(uri.getHost()) || "juflowai.com".equalsIgnoreCase(uri.getHost()));
        }catch(Exception ignored){return false;}
    }
    private static final class Attempt {
        ApiFamily route;
        String url;
        String outcome="error";
        int status=0;
        String text;
        String errorCode="";
        String errorType="";
        String errorClassification="";
        Map<String,String> responseDiagnostics=new LinkedHashMap<>();
        String exceptionType="";
        String finishReason="";
        long rawContentChars=0;
        long reasoningChars=0;
        Map<String,Object> usage=new LinkedHashMap<>();
        long latencyMs;
        boolean sent=false;
        boolean usageKnown=false;
        boolean nativeToolRequest=false;
        String providerId="";
        String providerModel="";
        long inTokens=0;
        long outTokens=0;
        Map<String,Object> details(){
            Map<String,Object> m=new LinkedHashMap<>();
            m.put("route",route.name());m.put("http_status",status);m.put("outcome",outcome);
            m.put("latency_ms",latencyMs);m.put("request_sent",sent);
            m.put("native_tool_request",nativeToolRequest);
            m.put("provider",providerId);m.put("provider_model",providerModel);
            if("juflow".equals(providerId)){
                m.put("input_usd_per_million",envUsd("JUFLOW_INPUT_USD_PER_MILLION"));
                m.put("output_usd_per_million",envUsd("JUFLOW_OUTPUT_USD_PER_MILLION"));
            }
            m.put("usage_reported",usageKnown);m.put("usage",new LinkedHashMap<>(usage));
            m.put("content_chars",rawContentChars);m.put("reasoning_chars",reasoningChars);
            if(!finishReason.isBlank())m.put("finish_reason",finishReason);
            if(usageKnown){m.put("input_tokens",inTokens);m.put("output_tokens",outTokens);}
            if(!errorCode.isBlank())m.put("error_code",errorCode);
            if(!errorType.isBlank())m.put("error_type",errorType);
            if(!errorClassification.isBlank())m.put("provider_error_classification",errorClassification);
            if(!responseDiagnostics.isEmpty())m.put("response_diagnostics",new LinkedHashMap<>(responseDiagnostics));
            if(!exceptionType.isBlank())m.put("exception_class",exceptionType);
            return m;
        }
    }
    private static Long tokenValue(Map<String,Object> usage,String main,String alt){
        Object n=usage.containsKey(main)?usage.get(main):usage.get(alt);
        if(n instanceof Number v)return Math.max(0L,v.longValue());
        return null;
    }
    private static void readUsage(Attempt a,Object raw){
        if(!(raw instanceof Map<?,?> m))return;
        for(var e:m.entrySet())if(e.getKey() instanceof String k)a.usage.put(k,e.getValue());
        Long in=tokenValue(a.usage,"input_tokens","prompt_tokens");
        Long out=tokenValue(a.usage,"output_tokens","completion_tokens");
        if(in!=null && out!=null){a.usageKnown=true;a.inTokens=in;a.outTokens=out;}
    }
    private static String shortSafe(Object value){
        if(!(value instanceof String text))return "";
        return text.matches("[A-Za-z0-9._:/-]{1,80}")?text:"";
    }
    static String classifyProviderError(Object rawMessage){
        if(!(rawMessage instanceof String message) || message.isBlank())return "";
        String m=message.toLowerCase(Locale.ROOT);
        if(m.contains("requests per minute") || m.contains("request per minute")
            || m.contains("requests/minute") || m.matches(".*\\brpm\\b.*"))
            return "rate_limit_rpm";
        if(m.contains("tokens per minute") || m.contains("token per minute")
            || m.contains("tokens/minute") || m.matches(".*\\btpm\\b.*"))
            return "rate_limit_tpm";
        if(m.contains("quota") || m.contains("billing") || m.contains("insufficient")
            || m.contains("account balance") || m.contains("credit balance") || m.contains("allowance"))
            return "quota_or_billing";
        if(m.contains("overloaded") || m.contains("capacity") || m.contains("temporarily unavailable")
            || m.contains("model is busy") || m.contains("server is busy"))
            return "provider_capacity";
        if(m.contains("rate limit") || m.contains("too many requests") || m.contains("429"))
            return "rate_limit_unspecified";
        return "provider_error";
    }
    private static void captureResponseDiagnostics(HttpResponse<?> response,Attempt attempt){
        for(String name:List.of("retry-after","ratelimit-limit","ratelimit-remaining","ratelimit-reset",
            "x-ratelimit-limit-requests","x-ratelimit-remaining-requests","x-ratelimit-reset-requests",
            "x-ratelimit-limit-tokens","x-ratelimit-remaining-tokens","x-ratelimit-reset-tokens",
            "x-request-id","request-id","cf-ray")){
            response.headers().firstValue(name).ifPresent(value->{
                String safe=value.replaceAll("[\\p{Cntrl}]"," ").trim();
                if(!safe.isEmpty())attempt.responseDiagnostics.put(name,safe.substring(0,Math.min(120,safe.length())));
            });
        }
    }
    private static String cleanModelText(String raw,String fallbackReasoning,boolean expectActionJson){
        String text=raw==null?"":raw.strip();
        if(!text.isEmpty()){
            String withoutThink=THINK_CLOSED.matcher(text).replaceAll(" ").strip();
            int unclosed=withoutThink.toLowerCase(Locale.ROOT).indexOf("<think>");
            if(unclosed>=0){
                String before=withoutThink.substring(0,unclosed).strip();
                String after=withoutThink.substring(unclosed+7).strip();
                if(expectActionJson && ACTION_JSON_KEY.matcher(after).find()){
                    Map<?,?> extracted=Json.extractObject(after);
                    if(extracted!=null)withoutThink=Json.stringify(extracted);
                    else withoutThink=before;
                }else{
                    withoutThink=before;
                }
            }
            if(!withoutThink.isBlank())return withoutThink;
        }
        // Only for structured JSON action calls (NEVER for public speech): if content was empty
        // because a reasoning model placed its final {"approve":...}/{"team":...} inside reasoning_content,
        // extract ONLY the validated JSON action object, never raw reasoning text.
        if(expectActionJson && fallbackReasoning!=null && !fallbackReasoning.isBlank()
            && ACTION_JSON_KEY.matcher(fallbackReasoning).find()){
            Map<?,?> extracted=Json.extractObject(fallbackReasoning);
            if(extracted!=null && (extracted.containsKey("team")||extracted.containsKey("approve")
                ||extracted.containsKey("fail")||extracted.containsKey("target"))){
                return Json.stringify(extracted);
            }
        }
        return "";
    }
    private Attempt request(ApiFamily route,String system,String user,double temperature,int maxTokens,int requestTimeoutSec,long deadlineNanos,String toolName){
        return request(primaryProvider,route,system,user,temperature,maxTokens,requestTimeoutSec,deadlineNanos,toolName);
    }
    private Attempt request(ProviderConfig provider,ApiFamily route,String system,String user,double temperature,int maxTokens,int requestTimeoutSec,long deadlineNanos,String toolName){
        Attempt a=new Attempt();a.route=route;a.providerId=provider.id;a.providerModel=provider.model;a.url=provider.endpointFor(route);
        long attemptStarted=System.nanoTime();
        boolean expectActionJson=ACTION_JSON_KEY.matcher(user).find() || system.contains("合法 JSON 对象");
        try{
            long timeLeft=remainingMillis(deadlineNanos);
            if(timeLeft<1000){a.outcome="deadline_exhausted";return a;}
            if(costStopReached(provider.id)){a.outcome="cost_budget_stop_or_usage_unknown";return a;}
            int effectiveMaxTokens=provider.go?Math.max(maxTokens,route==ApiFamily.OPENAI_RESPONSES?512:384):maxTokens;
            if(provider.model.toLowerCase(Locale.ROOT).contains("deepseek"))
                effectiveMaxTokens=Math.max(effectiveMaxTokens,boundedInt(System.getenv().getOrDefault("AVALON_DEEPSEEK_MIN_OUTPUT_TOKENS","640"),640,384,1024));
            final String payload;
            String mode=System.getenv().getOrDefault("AVALON_NATIVE_TOOL_CALLING","auto");
            boolean nativeTool=toolName!=null && ("1".equals(mode)
                || (!"0".equals(mode) && !"false".equalsIgnoreCase(mode)
                    && ((provider.go && official(provider.endpointFor(route))) || "juflow".equals(provider.id))));
            a.nativeToolRequest=nativeTool;
            Map<String,Object> body;
            if(route==ApiFamily.ANTHROPIC_MESSAGES){
                body=new LinkedHashMap<>(Map.of("model",provider.model,"system",system,
                    "messages",List.of(Map.of("role","user","content",user)),"max_tokens",effectiveMaxTokens));
            }else if(route==ApiFamily.OPENAI_RESPONSES){
                body=new LinkedHashMap<>(Map.of("model",provider.model,"instructions",system,"input",user,
                    "max_output_tokens",effectiveMaxTokens));
            }else{
                body=new LinkedHashMap<>(Map.of("model",provider.model,"messages",List.of(Map.of("role","system","content",system),
                    Map.of("role","user","content",user)),"temperature",temperature,"max_tokens",effectiveMaxTokens));
            }
            if(nativeTool)GameToolCalling.attach(body,route,toolName);
            payload=Json.stringify(body);
            HttpRequest.Builder builder=HttpRequest.newBuilder(URI.create(a.url))
                .header("Authorization","Bearer "+provider.key)
                .header("Content-Type","application/json")
                .timeout(Duration.ofMillis(Math.max(200L,
                    Math.min(requestTimeoutSec*1000L,remainingMillis(deadlineNanos)-350L))))
                .POST(HttpRequest.BodyPublishers.ofString(payload));
            if(provider.go)builder.header("User-Agent","avalon-singleplayer/1.0").header("x-opencode-session",provider.session);
            if(route==ApiFamily.ANTHROPIC_MESSAGES)builder.header("anthropic-version","2023-06-01");
            // Bound physical HTTP calls, not just the number of logical decisions.
            String limit=System.getenv("AVALON_REAL_AUDIT_MAX_TOTAL_CALLS");
            if(Thread.currentThread().isInterrupted()){a.outcome="interrupted";return a;}
            if(limit!=null && GLOBAL_HTTP_REQUESTS.incrementAndGet()>boundedInt(limit,1500,1,10000)){
                a.outcome="global_test_http_budget_exhausted";return a;
            }
            a.sent=true;
            HttpResponse<String> response=HTTP.send(builder.build(),HttpResponse.BodyHandlers.ofString());
            a.status=response.statusCode();
            captureResponseDiagnostics(response,a);
            Object parsed;
            try{parsed=Json.parse(response.body());}
            catch(Exception e){a.outcome=a.status==200?"invalid_json_response":"http_"+a.status;return a;}
            if(!(parsed instanceof Map<?,?> data)){
                a.outcome=a.status==200?"unrecognized_response":"http_"+a.status;return a;
            }
            if(data.get("error") instanceof Map<?,?> err){
                a.errorCode=shortSafe(err.get("code"));a.errorType=shortSafe(err.get("type"));
                a.errorClassification=classifyProviderError(err.get("message"));
                if(data.get("usage")==null)readUsage(a,err.get("usage"));
            }
            readUsage(a,data.get("usage"));
            // Provider errors may also expose billable tokens. Read before early return.
            if(a.status!=200){a.outcome="http_"+a.status;return a;}
            if(data.get("opencode") instanceof Map<?,?> opencode){
                for(var e:opencode.entrySet())if(e.getKey() instanceof String k &&
                    ("allowance".equals(k)||"cost".equals(k)))a.usage.put("opencode_"+k,e.getValue());
            }
            if(nativeTool){
                GameToolCalling.Result tool=GameToolCalling.extract(data,route,toolName);
                a.text=tool.json();
                a.outcome=tool.success()?"success":"tool_"+tool.error();
                a.finishReason="native_tool_call";
                a.rawContentChars=a.text==null?0:a.text.length();
                return a;
            }
            StringBuilder text=new StringBuilder();
            StringBuilder reasoningFallback=new StringBuilder();
            if(route==ApiFamily.ANTHROPIC_MESSAGES){
                a.finishReason=shortSafe(data.get("stop_reason"));
                Object contents=data.get("content");
                if(contents instanceof String s)text.append(s);
                if(contents instanceof List<?> list)for(Object item:list){
                    if(item instanceof Map<?,?> block){
                        if("text".equals(block.get("type")) && block.get("text") instanceof String s)text.append(s);
                        else if("thinking".equals(block.get("type")) && block.get("thinking") instanceof String s)reasoningFallback.append(s);
                    }else if(item instanceof String s)text.append(s);
                }
            }else if(route==ApiFamily.OPENAI_RESPONSES){
                a.finishReason=shortSafe(data.get("status"));
                if(data.get("output_text") instanceof String s)text.append(s);
                if(text.isEmpty() && data.get("output") instanceof List<?> outs)for(Object item:outs){
                    if(item instanceof Map<?,?> block){
                        if(block.get("text") instanceof String s && ("output_text".equals(block.get("type"))||"text".equals(block.get("type"))))text.append(s);
                        if(block.get("content") instanceof List<?> parts)
                            for(Object part:parts)if(part instanceof Map<?,?> p &&
                                ("output_text".equals(p.get("type"))||"text".equals(p.get("type")))
                                && p.get("text") instanceof String s)text.append(s);
                    }
                }
            }else{
                Object choices=data.get("choices");
                if(choices instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?,?> choice){
                    a.finishReason=shortSafe(choice.get("finish_reason"));
                    if(choice.get("message") instanceof Map<?,?> message){
                        Object content=message.get("content");
                        if(content instanceof String s)text.append(s);
                        if(content instanceof List<?> parts)for(Object part:parts)
                            if(part instanceof Map<?,?> segment && ("text".equals(segment.get("type"))||"output_text".equals(segment.get("type"))) &&
                                segment.get("text") instanceof String s)text.append(s);
                        if(message.get("reasoning_content") instanceof String rc)reasoningFallback.append(rc);
                        else if(message.get("reasoning") instanceof String r)reasoningFallback.append(r);
                    }else if(choice.get("text") instanceof String s){
                        text.append(s);
                    }
                }
            }
            a.rawContentChars=text.length();a.reasoningChars=reasoningFallback.length();
            a.text=cleanModelText(text.toString(),reasoningFallback.toString(),expectActionJson);
            a.outcome=a.text.isBlank()?"empty_or_unrecognized_output":"success";
        }catch(java.net.http.HttpTimeoutException e){a.outcome="timeout";a.exceptionType=e.getClass().getSimpleName();}
        catch(java.net.UnknownHostException e){a.outcome="dns_failure";a.exceptionType=e.getClass().getSimpleName();}
        catch(java.io.IOException e){a.outcome="io_error";a.exceptionType=e.getClass().getSimpleName();}
        catch(InterruptedException e){Thread.currentThread().interrupt();a.outcome="interrupted";a.exceptionType=e.getClass().getSimpleName();}
        catch(Exception e){a.outcome="parse_or_protocol_error";a.exceptionType=e.getClass().getSimpleName();}
        finally{a.latencyMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-attemptStarted);}
        return a;
    }

    private static boolean isRetryableOutcome(String outcome, boolean preflight){
        if(outcome==null)return false;
        // Never retry auth/permission denials or thread interruptions
        if("http_401".equals(outcome)||"http_403".equals(outcome)||"interrupted".equals(outcome)||"dns_failure".equals(outcome))return false;
        if(preflight){
            return "empty_or_unrecognized_output".equals(outcome);
        }
        return outcome.startsWith("tool_") ||
               "empty_or_unrecognized_output".equals(outcome) ||
               "invalid_schema_or_content".equals(outcome) ||
               "timeout".equals(outcome) ||
               "io_error".equals(outcome) ||
               "invalid_json_response".equals(outcome) ||
               "unrecognized_response".equals(outcome) ||
               "parse_or_protocol_error".equals(outcome) ||
               "http_408".equals(outcome) ||
               "http_429".equals(outcome) ||
               "http_500".equals(outcome) ||
               "http_502".equals(outcome) ||
               "http_503".equals(outcome) ||
               "http_504".equals(outcome) ||
               "http_524".equals(outcome);
    }

    private static String compactPromptForRetry(String user){
        if(user==null || user.length()<=4200)return user;
        String head=user.substring(0,1100);
        String tail=user.substring(user.length()-2600);
        return head+"\n...(中间历史已精简以加速响应)...\n"+tail;
    }

    String complete(String system,String user,double temperature,int maxTokens){
        return completeValid(system,user,temperature,maxTokens,null,null);
    }

    String completeValid(String system,String user,double temperature,int maxTokens,
                         Predicate<String> validator,String retryHint){
        return completeValidInternal(system,user,temperature,maxTokens,validator,retryHint,null);
    }
    String completeToolValid(String system,String user,double temperature,int maxTokens,
                             Predicate<String> validator,String retryHint,String toolName){
        if(!GameToolCalling.supported(toolName))throw new IllegalArgumentException("Unregistered tool");
        Predicate<String> schemaAndAction = candidate -> {
            Map<?,?> parsed = Json.extractObject(candidate);
            return parsed != null && GameToolCalling.validArguments(toolName,parsed)
                && (validator == null || validator.test(candidate));
        };
        return completeValidInternal(system,user,temperature,maxTokens,schemaAndAction,retryHint,toolName,primaryProvider,true);
    }
    String completeFallbackToolValid(String system,String user,double temperature,int maxTokens,
                                     Predicate<String> validator,String retryHint,String toolName){
        if(!GameToolCalling.supported(toolName))throw new IllegalArgumentException("Unregistered tool");
        if(juflowFallbackProvider==null)return null;
        Predicate<String> schemaAndAction = candidate -> {
            Map<?,?> parsed = Json.extractObject(candidate);
            return parsed != null && GameToolCalling.validArguments(toolName,parsed)
                && (validator == null || validator.test(candidate));
        };
        return completeValidInternal(system,user,temperature,maxTokens,schemaAndAction,retryHint,toolName,
            juflowFallbackProvider,false);
    }
    private String completeValidInternal(String system,String user,double temperature,int maxTokens,
                         Predicate<String> validator,String retryHint,String toolName){
        return completeValidInternal(system,user,temperature,maxTokens,validator,retryHint,toolName,primaryProvider,true);
    }
    private String completeValidInternal(String system,String user,double temperature,int maxTokens,
                         Predicate<String> validator,String retryHint,String toolName,
                         ProviderConfig initialProvider,boolean allowProviderFallback){
        int call=calls.incrementAndGet();
        long started=System.nanoTime();
        String outcome="error";
        int status=0;
        String errorClass="";
        String result=null;
        Map<String,Object> usage=new LinkedHashMap<>();
        List<Map<String,Object>> attempts=new ArrayList<>();
        long inTotal=0,outTotal=0;
        int knownUsage=0,unknownUsage=0;
        long deadlineNanos=ACTION_DEADLINE.get()!=null?ACTION_DEADLINE.get()
            :System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(decisionBudgetMillis());
        String effectiveRoute=(initialProvider==primaryProvider?preferredFamily:ApiFamily.CHAT_COMPLETIONS).name();
        boolean actualOfficial=official(initialProvider.endpointFor(initialProvider==primaryProvider?preferredFamily:ApiFamily.CHAT_COMPLETIONS));
        boolean followupBlockedByCostGuard=false;
        String followupNotSentOutcome="";
        String primaryFailureOutcome="";
        boolean primaryCircuitOpen=false;
        boolean usedFallback=initialProvider==juflowFallbackProvider;
        ProviderConfig activeProvider=initialProvider;
        ApiFamily currentRoute=activeProvider==primaryProvider?preferredFamily:ApiFamily.CHAT_COMPLETIONS;
        lastUsageComplete=false;
        if(initialProvider==null || initialProvider.key.isBlank())outcome="not_configured";
        else if(call>maxCalls)outcome="quota_calls_exhausted";
        else{
            String key=circuitKey(primaryProvider.id,model);
            if(allowProviderFallback && activeProvider==primaryProvider && juflowFallbackProvider!=null
                && OPEN_PROVIDER_CIRCUITS.contains(key)){
                activeProvider=juflowFallbackProvider;
                currentRoute=ApiFamily.CHAT_COMPLETIONS;
                usedFallback=true;
                primaryCircuitOpen=true;
                primaryFailureOutcome="previous_primary_failure_circuit_open";
            }
            String activeTool=toolName;
            boolean protocolFallback=false;
            Attempt latest=request(activeProvider,currentRoute,system,user,temperature,maxTokens,timeout,deadlineNanos,activeTool);
            if("success".equals(latest.outcome) && validator!=null && !validator.test(latest.text)){
                latest.outcome="invalid_schema_or_content";
            }
            if(latest.sent){attempts.add(latest.details());accountAttempt(activeProvider,latest);}
            else{outcome=latest.outcome;}

            // OpenCode Go DeepSeek is primary for seats 2/6. A provider capacity,
            // rate-limit, transport, or timeout failure opens a shared circuit so
            // both seats move to Juflow instead of hammering the same failing route.
            boolean primaryNeedsFailover=activeProvider==primaryProvider && allowProviderFallback
                && juflowFallbackProvider!=null
                && (failoverEligible(latest.outcome) || "cost_budget_stop_or_usage_unknown".equals(latest.outcome));
            if(primaryNeedsFailover){
                primaryFailureOutcome=latest.outcome;
                OPEN_PROVIDER_CIRCUITS.add(key);
                activeProvider=juflowFallbackProvider;
                currentRoute=ApiFamily.CHAT_COMPLETIONS;
                usedFallback=true;
                Attempt alternate=request(activeProvider,currentRoute,system,user,temperature,maxTokens,timeout,deadlineNanos,activeTool);
                if("success".equals(alternate.outcome) && validator!=null && !validator.test(alternate.text))
                    alternate.outcome="invalid_schema_or_content";
                if(alternate.sent){attempts.add(alternate.details());accountAttempt(activeProvider,alternate);}
                else{
                    followupNotSentOutcome=alternate.outcome;
                    followupBlockedByCostGuard="cost_budget_stop_or_usage_unknown".equals(alternate.outcome);
                }
                latest=alternate;
            }

            int maxAttempts=preflightMode && toolName==null?2:3;
            while(!"success".equals(latest.outcome) && attempts.size()<maxAttempts &&
                  latest.sent && !Thread.currentThread().isInterrupted() && remainingMillis(deadlineNanos)>1000){
                if(activeProvider.go && currentRoute==ApiFamily.ANTHROPIC_MESSAGES &&
                    ("http_400".equals(latest.outcome)||"empty_or_unrecognized_output".equals(latest.outcome))){
                    currentRoute=ApiFamily.CHAT_COMPLETIONS;
                    Attempt alt=request(activeProvider,currentRoute,system,user,temperature,Math.max(384,maxTokens),timeout,deadlineNanos,activeTool);
                    if("success".equals(alt.outcome)){
                        if(validator!=null && !validator.test(alt.text))alt.outcome="invalid_schema_or_content";
                        else if(activeProvider==primaryProvider)preferredFamily=ApiFamily.CHAT_COMPLETIONS;
                    }
                    if(!alt.sent){
                        followupNotSentOutcome=alt.outcome;
                        followupBlockedByCostGuard="cost_budget_stop_or_usage_unknown".equals(alt.outcome);
                        break;
                    }
                    attempts.add(alt.details());accountAttempt(activeProvider,alt);
                    latest=alt;
                    continue;
                }
                if("http_400".equals(latest.outcome) && activeTool!=null){
                    activeTool=null;protocolFallback=true;
                }else if(!isRetryableOutcome(latest.outcome,preflightMode))break;

                String prevOutcome=latest.outcome;
                if("timeout".equals(prevOutcome)||"io_error".equals(prevOutcome)||prevOutcome.startsWith("http_5")||"http_429".equals(prevOutcome)){
                    try{
                        long backoff=220L*attempts.size();
                        if(remainingMillis(deadlineNanos)<=backoff+1000L)break;
                        Thread.sleep(backoff);
                    }catch(InterruptedException ie){Thread.currentThread().interrupt();break;}
                }
                String retryUser=("timeout".equals(prevOutcome)||"io_error".equals(prevOutcome))
                    ? compactPromptForRetry(user) : user;
                if("invalid_schema_or_content".equals(prevOutcome) && retryHint!=null && !retryHint.isBlank()){
                    retryUser=retryUser+"\n"+retryHint;
                }else if("empty_or_unrecognized_output".equals(prevOutcome)){
                    retryUser=retryUser+"\n请务必直接给出简短的最终可见文本或要求的JSON，不要输出思考过程，不要留空。";
                }else if("timeout".equals(prevOutcome)){
                    retryUser=retryUser+"\n请直接给出最终简明结果，省略冗长推理。";
                }
                int retryTokens="empty_or_unrecognized_output".equals(prevOutcome)
                    ? Math.max(896,maxTokens*3) : Math.max(512,maxTokens*2);
                int retryTimeout="timeout".equals(prevOutcome)
                    ? Math.min(45,timeout+6) : timeout;
                double retryTemp="invalid_schema_or_content".equals(prevOutcome) && retryHint!=null && retryHint.contains("重复")
                    ? Math.min(0.92,temperature+0.12) : temperature;
                Attempt retry=request(activeProvider,currentRoute,system,retryUser,retryTemp,retryTokens,retryTimeout,deadlineNanos,activeTool);
                if("success".equals(retry.outcome) && validator!=null && !validator.test(retry.text))
                    retry.outcome="invalid_schema_or_content";
                if(!retry.sent){
                    followupNotSentOutcome=retry.outcome;
                    followupBlockedByCostGuard="cost_budget_stop_or_usage_unknown".equals(retry.outcome);
                    break;
                }
                attempts.add(retry.details());accountAttempt(activeProvider,retry);
                latest=retry;
            }
            outcome=latest.outcome;status=latest.status;errorClass=latest.exceptionType;
            if(!"success".equals(outcome) && remainingMillis(deadlineNanos)<=1000L &&
               isRetryableOutcome(outcome,preflightMode))outcome="deadline_exhausted";
            result=latest.text;
            for(Map<String,Object> attempt:attempts){
                if(Boolean.TRUE.equals(attempt.get("usage_reported"))){
                    knownUsage++;
                    inTotal+=((Number)attempt.get("input_tokens")).longValue();
                    outTotal+=((Number)attempt.get("output_tokens")).longValue();
                }else unknownUsage++;
            }
            usage.put("input_tokens",inTotal);usage.put("output_tokens",outTotal);
            usage.put("native_to_legacy_protocol_fallback",protocolFallback);
            usage.put("usage_reported_attempts",knownUsage);usage.put("usage_missing_attempts",unknownUsage);
            lastUsageComplete=unknownUsage==0 && !attempts.isEmpty();
            effectiveRoute=latest.route.name();actualOfficial=official(latest.url);
            if(!latest.providerId.isBlank())activeProviderId=latest.providerId;
            if(!latest.providerModel.isBlank())activeModel=latest.providerModel;
        }
        LinkedHashMap<String,Object> entry=new LinkedHashMap<>();
        entry.put("kind","model_call");entry.put("seat",seat);entry.put("model",model);
        entry.put("primary_model",model);entry.put("effective_model",activeModel);
        entry.put("primary_provider",primaryProvider.id);entry.put("provider",activeProviderId);
        entry.put("fallback_used",usedFallback);entry.put("primary_circuit_open",primaryCircuitOpen);
        if(!primaryFailureOutcome.isBlank())entry.put("primary_failure_outcome",primaryFailureOutcome);
        if(toolName!=null)entry.put("requested_tool",toolName);
        entry.put("family",family.name());entry.put("effective_family",effectiveRoute);
        entry.put("session",session);entry.put("call_index",call);
        entry.put("endpoint_official",actualOfficial);
        entry.put("outcome",outcome);entry.put("http_status",status);entry.put("exception_class",errorClass);
        entry.put("attempts",attempts);entry.put("physical_http_requests",attempts.size());
        entry.put("usage_complete",unknownUsage==0 && !attempts.isEmpty());
        entry.put("end_to_end_budget_ms",decisionBudgetMillis());
        entry.put("retries",Math.max(0,attempts.size()-1));
        entry.put("followup_blocked_by_cost_guard",followupBlockedByCostGuard);
        if(!followupNotSentOutcome.isBlank())entry.put("followup_not_sent_outcome",followupNotSentOutcome);
        entry.put("latency_ms",(System.nanoTime()-started)/1_000_000.0);
        entry.put("system_chars",system.length());entry.put("user_chars",user.length());
        entry.put("completion_chars",result==null?0:result.length());entry.put("usage",usage);
        if("1".equals(System.getenv("AVALON_AUDIT_PRIVATE_PROMPTS"))){
            entry.put("system_prompt",system);entry.put("user_prompt",user);
            entry.put("raw_completion",result==null?"":result);
        }
        lastOutcome=outcome;
        AuditLog.record(entry);
        return "success".equals(outcome)?result:null;
    }
}
