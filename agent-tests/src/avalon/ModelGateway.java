package avalon;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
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
    static final int MAX_PROVIDER_RESPONSE_BYTES=2_000_000;
    private static final class ResponseTooLargeException extends IOException {
        ResponseTooLargeException(){super("Provider response exceeds byte limit");}
    }
    private static final class CappedBodySubscriber implements HttpResponse.BodySubscriber<String> {
        private final CompletableFuture<String> body=new CompletableFuture<>();
        private final ByteArrayOutputStream bytes;
        private final boolean declaredTooLarge;
        private Flow.Subscription subscription;
        private int received;

        CappedBodySubscriber(long declaredLength){
            declaredTooLarge=declaredLength>MAX_PROVIDER_RESPONSE_BYTES;
            int initialCapacity=declaredLength>0
                ?(int)Math.min(declaredLength,8192L):32;
            bytes=new ByteArrayOutputStream(initialCapacity);
        }
        @Override public CompletionStage<String> getBody(){return body;}
        @Override public void onSubscribe(Flow.Subscription next){
            if(subscription!=null){next.cancel();return;}
            subscription=next;
            if(declaredTooLarge){reject();return;}
            subscription.request(1);
        }
        @Override public void onNext(List<ByteBuffer> items){
            if(body.isDone())return;
            long total=received;
            for(ByteBuffer item:items){
                total+=item.remaining();
                if(total>MAX_PROVIDER_RESPONSE_BYTES){reject();return;}
            }
            byte[] chunk=new byte[8192];
            for(ByteBuffer item:items)while(item.hasRemaining()){
                int count=Math.min(item.remaining(),chunk.length);
                item.get(chunk,0,count);
                bytes.write(chunk,0,count);
            }
            received=(int)total;
            subscription.request(1);
        }
        @Override public void onError(Throwable error){body.completeExceptionally(error);}
        @Override public void onComplete(){
            if(!body.isDone())body.complete(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
        }
        private void reject(){
            if(subscription!=null)subscription.cancel();
            body.completeExceptionally(new ResponseTooLargeException());
        }
    }
    static HttpResponse.BodySubscriber<String> limitedBodySubscriber(long declaredLength){
        return new CappedBodySubscriber(declaredLength);
    }
    private static long declaredContentLength(HttpHeaders headers){
        List<String> values=headers.allValues("Content-Length");
        if(values.isEmpty())return -1L;
        long expected=-1L;
        try{
            for(String value:values)for(String token:value.split(",")){
                long parsed=Long.parseLong(token.trim());
                if(parsed<0 || (expected>=0 && parsed!=expected))return Long.MAX_VALUE;
                expected=parsed;
            }
        }catch(NumberFormatException ignored){return Long.MAX_VALUE;}
        return expected;
    }
    private static HttpResponse.BodyHandler<String> limitedStringBodyHandler(){
        return info->limitedBodySubscriber(declaredContentLength(info.headers()));
    }
    private static boolean responseTooLarge(Throwable error){
        for(Throwable current=error;current!=null;current=current.getCause())
            if(current instanceof ResponseTooLargeException)return true;
        return false;
    }
    static final String GO_CHAT="https://opencode.ai/inference/go/openai/v1/chat/completions";
    static final String GO_MESSAGES="https://opencode.ai/inference/go/anthropic/v1/messages";
    static final String GO_RESPONSES="https://opencode.ai/inference/go/openai/v1/responses";
    static final String DEEPSEEK_CHAT="https://api.deepseek.com/chat/completions";
    static final String GLM_CHAT="https://open.bigmodel.cn/api/paas/v4/chat/completions";
    // Immutable leading prompt shared by every seat, phase, retry, provider route and game.
    // Seat persona, secret role and live game state always follow this prefix (see AvalonRules).
    static final String CACHE_STABLE_SYSTEM_PREFIX=AvalonRules.STABLE_PREFIX;
    private static String cacheStableSystem(String dynamicSystem){
        return CACHE_STABLE_SYSTEM_PREFIX+"\n\n"+(dynamicSystem==null?"":dynamicSystem);
    }
    /** Explicit cache breakpoints for Anthropic-compatible routes; set AVALON_ANTHROPIC_CACHE_CONTROL=0 to disable. */
    static boolean anthropicCacheControl(){
        return !"0".equals(System.getenv().getOrDefault("AVALON_ANTHROPIC_CACHE_CONTROL","1").trim());
    }
    private static Map<String,Object> textBlock(String text,boolean breakpoint){
        LinkedHashMap<String,Object> block=new LinkedHashMap<>();
        block.put("type","text");block.put("text",text);
        if(breakpoint)block.put("cache_control",Map.of("type","ephemeral"));
        return block;
    }
    /** Anthropic system blocks: global rules, then seat/role layer; each ends at a cache breakpoint. */
    private static List<Map<String,Object>> anthropicSystem(String dynamicSystem){
        return List.of(textBlock(CACHE_STABLE_SYSTEM_PREFIX,true),
            textBlock(dynamicSystem==null||dynamicSystem.isBlank()?"（无额外设定）":dynamicSystem,true));
    }
    /** Splits the user prompt after the append-only public transcript so it can be cached separately. */
    private static Object anthropicUserContent(String user){
        int marker=user==null?-1:user.indexOf(AvalonRules.TRANSCRIPT_END);
        if(marker<0)return user;
        int cut=marker+AvalonRules.TRANSCRIPT_END.length();
        String tail=user.substring(cut).strip();
        if(tail.isEmpty())return user;
        return List.of(textBlock(user.substring(0,cut),true),textBlock(tail,false));
    }
    /**
     * Speech requests reuse the action tool block (tool calls disabled) so both request kinds
     * share one cached prefix. Off for the legacy GLM direct route, whose tool_choice only
     * accepts "auto"; AVALON_SPEECH_SHARED_TOOLS=0 disables it everywhere.
     */
    static boolean speechSharesToolPrefix(ProviderConfig provider){
        if("0".equals(System.getenv().getOrDefault("AVALON_SPEECH_SHARED_TOOLS","1").trim()))return false;
        return provider!=null && !"glm".equals(provider.id) && (!provider.web || provider.go);
    }

    // ---- Output budgets -------------------------------------------------------------
    // Reasoning models spend completion tokens on hidden reasoning before emitting the tool
    // call or speech. A 640-token cap made GLM-5.x, DeepSeek and GPT-6 stop with finish_reason=length
    // and no output in live games, so they get a much larger ceiling. max_tokens is a cap,
    // not a charge: unused budget costs nothing.
    static final int MAX_OUTPUT_TOKENS_CAP=8192;
    static boolean reasoningModel(String model){
        String m=model==null?"":model.toLowerCase(Locale.ROOT);
        return m.contains("deepseek") || m.startsWith("glm-5") || m.startsWith("gpt-6") || m.startsWith("gpt-5");
    }
    static int outputBudget(String model,boolean go,ApiFamily route,int requested,boolean nativeTool){
        int budget=requested;
        if(go)budget=Math.max(budget,nativeTool?768:(route==ApiFamily.OPENAI_RESPONSES?512:384));
        if(reasoningModel(model)){
            int toolFloor=boundedInt(System.getenv().getOrDefault("AVALON_REASONING_MIN_OUTPUT_TOKENS","3072"),3072,512,MAX_OUTPUT_TOKENS_CAP);
            if(model.toLowerCase(Locale.ROOT).contains("deepseek")){
                String legacy=System.getenv("AVALON_DEEPSEEK_MIN_OUTPUT_TOKENS");
                if(legacy!=null && !legacy.isBlank())toolFloor=Math.max(toolFloor,boundedInt(legacy,640,384,MAX_OUTPUT_TOKENS_CAP));
            }
            budget=Math.max(budget,nativeTool?toolFloor:Math.max(1536,toolFloor*3/4));
        }
        return Math.min(MAX_OUTPUT_TOKENS_CAP,budget);
    }
    static boolean truncatedFinish(ApiFamily route,Map<?,?> data,String finishReason){
        if(route==ApiFamily.OPENAI_RESPONSES){
            if(!"incomplete".equals(data.get("status")))return false;
            Object details=data.get("incomplete_details");
            return !(details instanceof Map<?,?> d) || d.get("reason")==null
                || String.valueOf(d.get("reason")).contains("max_output_tokens");
        }
        if(route==ApiFamily.ANTHROPIC_MESSAGES)return "max_tokens".equals(finishReason);
        return "length".equals(finishReason);
    }

    // ---- Shared provider circuit ----------------------------------------------------
    // Open circuits are half-open again after a cooldown so a transient OpenCode Go
    // DeepSeek outage does not pin seats #2/#6 to Juflow for the rest of the process.
    static long circuitCooldownMillis(){
        return boundedInt(System.getenv().getOrDefault("AVALON_PROVIDER_CIRCUIT_COOLDOWN_SECONDS","180"),180,5,3600)*1000L;
    }
    private static boolean circuitOpen(String key){
        Long opened=OPEN_PROVIDER_CIRCUITS.get(key);
        if(opened==null)return false;
        if(System.currentTimeMillis()-opened>=circuitCooldownMillis()){
            OPEN_PROVIDER_CIRCUITS.remove(key,opened);
            return false;
        }
        return true;
    }
    // Stable per seat for the whole process: OpenCode routes a session consistently,
    // so reusing it across games keeps the seat's L1+L2 prefix warm in provider caches.
    private static final String PROCESS_SESSION=UUID.randomUUID().toString().replace("-","").substring(0,20);
    static String stableSession(int seat){return "ses_"+PROCESS_SESSION+"_seat"+seat;}
    private static final AtomicInteger GLOBAL_HTTP_REQUESTS=new AtomicInteger();
    // One monotonic, end-to-end deadline per logical action; never reset for retries.
    private static final ThreadLocal<Long> ACTION_DEADLINE=new ThreadLocal<>();
    private static final Object COST_LOCK=new Object();
    // The launcher seeds this value with reconciled preflight spend before starting
    // the separate live-game JVM. In-flight reservations stay process-local because
    // every live-game request is made by this JVM.
    private static double observedCostUsd=envUsd("AVALON_AUDIT_INITIAL_COST_USD");
    private static double reservedCostUsd=0.0;
    private static final Set<String> UNKNOWN_USAGE_PROVIDERS=ConcurrentHashMap.newKeySet();
    private static final Map<String,Long> OPEN_PROVIDER_CIRCUITS=new ConcurrentHashMap<>();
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
        try{
            double value=Double.parseDouble(System.getenv().getOrDefault(key,"0"));
            return Double.isFinite(value)?Math.max(0,value):0;
        }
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
            case "gpt-5.4-nano" -> new double[]{0.20,1.25};
            case "deepseek-v4.1-flash","deepseek-flash","minimax-m3" -> new double[]{0.30,1.20};
            case "glm-5.3-flash" -> new double[]{0.15,0.50};
            case "glm-5.3" -> new double[]{1.40,4.40};
            case "mimo-v2.6-flash","mimo-v2.5" -> new double[]{0.14,0.28};
            case "qwen3.8-flash" -> new double[]{0.15,0.47};
            case "minimax-m3.1-flash" -> new double[]{0.15,0.60};
            case "mimo-v2.6-flash-free","beam-free","glm-4.7-flash" -> new double[]{0.0,0.0};
            default -> null;
        };
    }
    static boolean shouldBlockForCost(boolean preflight,boolean usageIncomplete,double observedUsd,double thresholdUsd){
        // A preflight is a bounded set of tiny connectivity probes. Continue probing
        // other configured seats after one provider returns unknown usage, but never
        // start live games while usage remains unknown. Known spend still stops probes.
        return thresholdUsd>0 && (observedUsd>=thresholdUsd || (usageIncomplete && !preflight));
    }
    static boolean costReservationFits(double observedUsd,double reservedUsd,double estimateUsd,double thresholdUsd){
        if(thresholdUsd<=0)return true;
        return Double.isFinite(observedUsd) && Double.isFinite(reservedUsd) && Double.isFinite(estimateUsd)
            && observedUsd>=0 && reservedUsd>=0 && estimateUsd>=0
            && observedUsd+reservedUsd<=thresholdUsd-estimateUsd;
    }
    static long inputTokenCeiling(String payload){
        // Provider tokenizers cannot produce more byte-fallback tokens than the UTF-8
        // request body; the fixed margin covers request framing outside JSON strings.
        return Math.max(1L,(long)payload.getBytes(StandardCharsets.UTF_8).length+256L);
    }
    private static double reservationCostUsd(ProviderConfig provider,String payload,int maxOutputTokens){
        double[] price=rates(provider.model,provider.id);
        if(price==null)return Double.NaN;
        return (inputTokenCeiling(payload)*price[0]+(long)maxOutputTokens*price[1])/1_000_000.0;
    }
    static boolean costGuardEnabled(){return envUsd("AVALON_AUDIT_COST_STOP_USD")>0;}
    static boolean juflowCostRatesConfigured(){
        return envUsd("JUFLOW_INPUT_USD_PER_MILLION")>0 && envUsd("JUFLOW_OUTPUT_USD_PER_MILLION")>0;
    }
    static boolean hasUnknownUsage(){return !UNKNOWN_USAGE_PROVIDERS.isEmpty();}
    static double currentObservedCostUsd(){
        synchronized(COST_LOCK){return observedCostUsd;}
    }
    private boolean reserveCost(ProviderConfig provider,String payload,int maxOutputTokens,Attempt attempt){
        double threshold=envUsd("AVALON_AUDIT_COST_STOP_USD");
        if(threshold<=0)return true;
        double estimate=reservationCostUsd(provider,payload,maxOutputTokens);
        synchronized(COST_LOCK){
            if(!preflightMode && UNKNOWN_USAGE_PROVIDERS.contains(provider.id))return false;
            if(!costReservationFits(observedCostUsd,reservedCostUsd,estimate,threshold))return false;
            reservedCostUsd+=estimate;
            attempt.reservedCostUsd=estimate;
            return true;
        }
    }
    private static void releaseReservation(Attempt attempt){
        synchronized(COST_LOCK){
            reservedCostUsd=Math.max(0,reservedCostUsd-attempt.reservedCostUsd);
            attempt.reservedCostUsd=0;
        }
    }
    private static void accountAttempt(ProviderConfig provider,Attempt attempt){
        double[] price=rates(provider.model,provider.id);
        boolean warn=false;
        double amount;
        synchronized(COST_LOCK){
            double reservation=attempt.reservedCostUsd;
            reservedCostUsd=Math.max(0,reservedCostUsd-reservation);
            attempt.reservedCostUsd=0;
            if(!attempt.usageKnown || price==null){
                UNKNOWN_USAGE_PROVIDERS.add(provider.id);
                // Unknown usage keeps its conservative reservation charged instead of
                // reopening budget for later preflight calls.
                observedCostUsd+=reservation;
            }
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
        final boolean go,web;
        ProviderConfig(String id,String key,String model,String endpoint,boolean go,String session){
            this(id,key,model,endpoint,go,session,false);
        }
        ProviderConfig(String id,String key,String model,String endpoint,boolean go,String session,boolean web){
            this.id=id;this.key=key;this.model=model;this.endpoint=endpoint;this.go=go;this.session=session;this.web=web;
        }
        String endpointFor(ApiFamily route){
            if(!go)return endpoint;
            return goEndpoint(route,web);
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
    static boolean failoverEligible(String outcome){
        return (outcome!=null && outcome.startsWith("tool_")) || "timeout".equals(outcome)||"io_error".equals(outcome)||"dns_failure".equals(outcome)
            ||"response_too_large".equals(outcome)
            ||"http_400".equals(outcome)||"http_404".equals(outcome)
            ||"http_408".equals(outcome)||"http_429".equals(outcome)||"http_500".equals(outcome)
            ||"http_502".equals(outcome)||"http_503".equals(outcome)||"http_504".equals(outcome)
            ||"http_524".equals(outcome);
    }
    private static final Pattern THINK_CLOSED=Pattern.compile("(?is)<think>.*?</think>");

    final int seat;
    final String model;
    final String key;
    final String endpoint;
    final boolean go;
    final boolean preflightMode;
    final ApiFamily family;
    private final ProviderConfig primaryProvider;
    private final ProviderConfig juflowFallbackProvider;
    private final ProviderConfig seatOneFallbackProvider;
    private volatile ApiFamily preferredFamily;
    volatile String lastOutcome="not_called";
    volatile String activeProviderId="opencode_go";
    volatile String activeModel="";
    volatile boolean lastUsageComplete=false;
    private final String session;
    private final AtomicInteger calls=new AtomicInteger();
    private final int maxCalls;
    private final int timeout;

    static String defaultModel(int seat){
        return switch(seat){
            case 1 -> "gpt-6-luna";
            case 2 -> "deepseek-v4.1-flash";
            case 3 -> "glm-5.3-flash";
            case 4 -> "glm-5.3-flash";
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
        this(seat,preflightCandidate,null,null);
    }
    ModelGateway(int seat,WebModelConfig config,String selectedModel){
        this(seat,null,config,selectedModel);
    }
    private ModelGateway(int seat,String preflightCandidate,WebModelConfig web,String selectedModel){
        this.seat=seat;
        this.session=stableSession(seat);
        this.preflightMode=preflightCandidate!=null;
        go=web==null?"opencode_go".equalsIgnoreCase(System.getenv().getOrDefault("AVALON_PROVIDER","glm").trim()):
            web.provider==WebModelConfig.Provider.OPENCODE_GO;
        if(web!=null){
            key=web.key;
            model=selectedModel;
            family=go?family(model):ApiFamily.CHAT_COMPLETIONS;
            endpoint=switch(web.provider){
                case OPENCODE_GO -> goEndpoint(family,true);
                case DEEPSEEK -> webEndpoint(DEEPSEEK_CHAT,"DEEPSEEK_ENDPOINT");
                case GLM -> webEndpoint(GLM_CHAT,"GLM_ENDPOINT");
            };
        }else if(go){
            key=System.getenv().getOrDefault("OPENCODE_GO_API_KEY","");
            model=preflightCandidate==null?System.getenv().getOrDefault("AVALON_SEAT_"+seat+"_MODEL",defaultModel(seat)):preflightCandidate;
            family=family(model);
            endpoint=goEndpoint(family);
        }else{
            key=System.getenv().getOrDefault("GLM_API_KEY","");
            model=System.getenv().getOrDefault("GLM_MODEL","glm-4-flash");
            family=ApiFamily.CHAT_COMPLETIONS;
            endpoint=System.getenv().getOrDefault("GLM_ENDPOINT",GLM_CHAT);
        }
        preferredFamily=family;
        String providerId=web!=null?web.provider.id:go?"opencode_go":"glm";
        primaryProvider=new ProviderConfig(providerId,key,model,endpoint,go,session,web!=null);
        activeProviderId=primaryProvider.id;activeModel=primaryProvider.model;
        String fallbackKey=System.getenv().getOrDefault("JUFLOW_API_KEY","");
        boolean fallbackRequested=web==null && "1".equals(System.getenv().getOrDefault("AVALON_DEEPSEEK_FALLBACK_ENABLED","0"));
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
        if(web==null && go && seat==1 && "gpt-6-luna".equalsIgnoreCase(model)){
            String fbModel=System.getenv().getOrDefault("AVALON_SEAT_1_FALLBACK_MODEL","gpt-5.4-nano").trim();
            ApiFamily fbFamily=family(fbModel);
            seatOneFallbackProvider=new ProviderConfig("opencode_go",key,fbModel,goEndpoint(fbFamily),true,session+"-seat1fb");
        }else seatOneFallbackProvider=null;
        maxCalls=boundedInt(System.getenv().getOrDefault("AVALON_AI_MAX_CALLS_PER_AGENT","80"),80,1,600);
        int baseTimeout=configuredTimeoutSeconds();
        // Reasoning endpoints (DeepSeek, GLM-5.3) need headroom for their larger output budget.
        if(!preflightMode && baseTimeout>=15 && reasoningModel(model)){
            timeout=Math.min(60,baseTimeout+15);
        }else if(!preflightMode && baseTimeout>=15 && model.startsWith("mimo-")){
            timeout=Math.min(45,baseTimeout+5);
        }else{
            timeout=baseTimeout;
        }
    }
    private static String goEndpoint(ApiFamily f){
        return goEndpoint(f,false);
    }
    private static String goEndpoint(ApiFamily f,boolean web){
        return switch(f){
            case CHAT_COMPLETIONS -> configuredEndpoint(GO_CHAT,"OPENCODE_GO_CHAT_ENDPOINT",web);
            case ANTHROPIC_MESSAGES -> configuredEndpoint(GO_MESSAGES,"OPENCODE_GO_MESSAGES_ENDPOINT",web);
            case OPENAI_RESPONSES -> configuredEndpoint(GO_RESPONSES,"OPENCODE_GO_RESPONSES_ENDPOINT",web);
        };
    }
    private static String configuredEndpoint(String official,String env,boolean web){
        return web?webEndpoint(official,env):System.getenv().getOrDefault(env,official);
    }
    private static String webEndpoint(String official,String env){
        if(!"1".equals(System.getenv("AVALON_ALLOW_TEST_ENDPOINT")))return official;
        try{
            URI test=URI.create(System.getenv().getOrDefault(env,official));
            if(("http".equals(test.getScheme())||"https".equals(test.getScheme())) && test.getUserInfo()==null &&
                ("127.0.0.1".equals(test.getHost())||"localhost".equals(test.getHost())))return test.toString();
        }catch(IllegalArgumentException ignored){}
        return official;
    }
    boolean enabled(){return !key.isBlank();}
    boolean fallbackEnabled(){return juflowFallbackProvider!=null;}
    boolean fallbackRequested(){return !primaryProvider.web && "1".equals(System.getenv().getOrDefault("AVALON_DEEPSEEK_FALLBACK_ENABLED","0"))
        && (seat==2||seat==6) && go && model.toLowerCase(Locale.ROOT).contains("deepseek");}
    boolean seatOneFallbackEnabled(){return seatOneFallbackProvider!=null;}
    boolean fallbackKeyPresent(){return !System.getenv().getOrDefault("JUFLOW_API_KEY","").isBlank();}
    boolean fallbackCostRatesConfigured(){return envUsd("JUFLOW_INPUT_USD_PER_MILLION")>0 && envUsd("JUFLOW_OUTPUT_USD_PER_MILLION")>0;}
    boolean officialEndpoint(){return official(endpoint);}
    static boolean official(String url){
        try{
            URI uri=URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost()!=null
                && Set.of("opencode.ai","juflowai.com","api.deepseek.com","open.bigmodel.cn").contains(uri.getHost().toLowerCase(Locale.ROOT));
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
        int maxTokensSent=0;
        double reservedCostUsd=0;
        Map<String,Object> details(){
            Map<String,Object> m=new LinkedHashMap<>();
            m.put("route",route.name());m.put("http_status",status);m.put("outcome",outcome);
            if(maxTokensSent>0)m.put("max_output_tokens",maxTokensSent);
            if(reservedCostUsd>0)m.put("cost_reservation_usd",reservedCostUsd);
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
    private static String cleanModelText(String raw){
        String text=raw==null?"":raw.strip();
        if(text.isEmpty())return "";
        String withoutThink=THINK_CLOSED.matcher(text).replaceAll(" ").strip();
        int unclosed=withoutThink.toLowerCase(Locale.ROOT).indexOf("<think>");
        if(unclosed>=0)withoutThink=withoutThink.substring(0,unclosed).strip();
        return withoutThink;
    }
    private Attempt request(ApiFamily route,String system,String user,double temperature,int maxTokens,int requestTimeoutSec,long deadlineNanos,String toolName){
        return request(primaryProvider,route,system,user,temperature,maxTokens,requestTimeoutSec,deadlineNanos,toolName);
    }
    private Attempt request(ProviderConfig provider,ApiFamily route,String system,String user,double temperature,int maxTokens,int requestTimeoutSec,long deadlineNanos,String toolName){
        Attempt a=new Attempt();a.route=route;a.providerId=provider.id;a.providerModel=provider.model;a.url=provider.endpointFor(route);
        long attemptStarted=System.nanoTime();
        try{
            long timeLeft=remainingMillis(deadlineNanos);
            if(timeLeft<1000){a.outcome="deadline_exhausted";return a;}
            boolean nativeTool=toolName!=null;
            boolean webDirect=provider.web && !provider.go;
            int effectiveMaxTokens=webDirect?Math.max(512,Math.min(1024,maxTokens)):
                outputBudget(provider.model,provider.go,route,maxTokens,nativeTool);
            a.maxTokensSent=effectiveMaxTokens;
            final String payload;
            a.nativeToolRequest=nativeTool;
            // Insertion-ordered bodies: model, tools, system/instructions, then messages/input.
            // Field order is fixed so identical prefixes serialize to identical bytes.
            LinkedHashMap<String,Object> body=new LinkedHashMap<>();
            body.put("model",provider.model);
            boolean breakpoints=route==ApiFamily.ANTHROPIC_MESSAGES && anthropicCacheControl();
            if(nativeTool)GameToolCalling.attach(body,route,toolName,breakpoints);
            else if(speechSharesToolPrefix(provider))GameToolCalling.attachDisabled(body,route,breakpoints);
            if(webDirect){
                body.put("thinking",Map.of("type","disabled"));
                body.remove("parallel_tool_calls");
                if(nativeTool && "glm".equals(provider.id)){
                    // BigModel only accepts auto. Offer only the requested tool and keep strict response validation.
                    body.put("tool_choice","auto");
                    body.put("tools",GameToolCalling.registry(route,false).stream()
                        .filter(tool->tool.get("function") instanceof Map<?,?> fn && toolName.equals(fn.get("name")))
                        .toList());
                }
            }
            if(route==ApiFamily.ANTHROPIC_MESSAGES){
                body.put("system",breakpoints?anthropicSystem(system):cacheStableSystem(system));
                // Breakpoint after the append-only transcript so the next turn reuses it.
                body.put("messages",List.of(Map.of("role","user","content",breakpoints?anthropicUserContent(user):user)));
                body.put("max_tokens",effectiveMaxTokens);
            }else if(route==ApiFamily.OPENAI_RESPONSES){
                body.put("instructions",cacheStableSystem(system));
                body.put("input",user);
                body.put("max_output_tokens",effectiveMaxTokens);
            }else{
                // One system message: some OpenAI-compatible backends drop or reject a second one.
                body.put("messages",List.of(
                    Map.of("role","system","content",cacheStableSystem(system)),
                    Map.of("role","user","content",user)));
                body.put("temperature",temperature);
                body.put("max_tokens",effectiveMaxTokens);
            }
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
            if(!reserveCost(provider,payload,effectiveMaxTokens,a)){
                a.outcome="cost_budget_stop_or_usage_unknown";return a;
            }
            if(limit!=null && GLOBAL_HTTP_REQUESTS.incrementAndGet()>boundedInt(limit,1500,1,10000)){
                releaseReservation(a);
                a.outcome="global_test_http_budget_exhausted";return a;
            }
            a.sent=true;
            HttpResponse<String> response=HTTP.send(builder.build(),limitedStringBodyHandler());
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
                if(route==ApiFamily.ANTHROPIC_MESSAGES)a.finishReason=shortSafe(data.get("stop_reason"));
                else if(route==ApiFamily.OPENAI_RESPONSES)a.finishReason=shortSafe(data.get("status"));
                else if(data.get("choices") instanceof List<?> choices && !choices.isEmpty()
                    && choices.get(0) instanceof Map<?,?> choice)a.finishReason=shortSafe(choice.get("finish_reason"));
                if(truncatedFinish(route,data,a.finishReason)){
                    // Output budget ran out (usually inside hidden reasoning). This is a request-size
                    // problem, not a provider failure: retry on the same provider with a larger budget.
                    a.outcome="output_truncated";
                    return a;
                }
                GameToolCalling.Result tool=GameToolCalling.extract(data,route,toolName);
                a.text=tool.json();
                a.outcome=tool.success()?"success":"tool_"+tool.error();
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
            a.text=cleanModelText(text.toString());
            a.outcome=a.text.isBlank()
                ?(truncatedFinish(route,data,a.finishReason)?"output_truncated":"empty_or_unrecognized_output")
                :"success";
        }catch(java.net.http.HttpTimeoutException e){a.outcome="timeout";a.exceptionType=e.getClass().getSimpleName();}
        catch(java.net.UnknownHostException e){a.outcome="dns_failure";a.exceptionType=e.getClass().getSimpleName();}
        catch(java.io.IOException e){a.outcome=responseTooLarge(e)?"response_too_large":"io_error";a.exceptionType=e.getClass().getSimpleName();}
        catch(InterruptedException e){Thread.currentThread().interrupt();a.outcome="interrupted";a.exceptionType=e.getClass().getSimpleName();}
        catch(Exception e){a.outcome="parse_or_protocol_error";a.exceptionType=e.getClass().getSimpleName();}
        finally{a.latencyMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-attemptStarted);}
        return a;
    }

    static long calculateBackoffMillis(String prevOutcome, int attemptCount){
        if("http_429".equals(prevOutcome)){
            long base=Math.min(5000L, 2500L * (1L << Math.min(10, Math.max(0, attemptCount - 1))));
            long jitter=java.util.concurrent.ThreadLocalRandom.current().nextLong(0, 501L);
            return base + jitter;
        }
        return 220L * attemptCount;
    }

    private static boolean isRetryableOutcome(String outcome, boolean preflight){
        if(outcome==null)return false;
        // Never retry auth/permission denials or thread interruptions
        if("http_401".equals(outcome)||"http_403".equals(outcome)||"interrupted".equals(outcome)||"dns_failure".equals(outcome))return false;
        if(preflight){
            return outcome.startsWith("tool_") || "invalid_schema_or_content".equals(outcome)
                || "empty_or_unrecognized_output".equals(outcome) || "output_truncated".equals(outcome);
        }
        return outcome.startsWith("tool_") ||
               "output_truncated".equals(outcome) ||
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

    /**
     * Structural compaction after a timeout: only the oldest part of the public transcript is
     * dropped (whole lines). Authoritative facts, the current situation, the agent's own notes
     * and the task instruction that follow the transcript marker are always kept verbatim.
     */
    static String compactPromptForRetry(String user){
        if(user==null || user.length()<=4200)return user;
        int marker=user.indexOf(AvalonRules.TRANSCRIPT_END);
        if(marker<0){
            String head=user.substring(0,1100);
            String tail=user.substring(user.length()-2600);
            return head+"\n...(中间历史已精简以加速响应)...\n"+tail;
        }
        String transcript=user.substring(0,marker);
        String rest=user.substring(marker);
        int keep=Math.max(1500,4200-Math.min(rest.length(),2700));
        if(transcript.length()<=keep)return user;
        String recent=transcript.substring(transcript.length()-keep);
        int lineStart=recent.indexOf('\n');
        if(lineStart>=0 && lineStart<recent.length()-1)recent=recent.substring(lineStart+1);
        return "公开对局记录（为加速重试，仅保留最近的完整记录；更早的投票和任务事实见下方 Java 权威公开事实）：\n"
            +recent+"\n"+rest;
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
    String completeJuflowToolValid(String system,String user,double temperature,int maxTokens,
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
                && circuitOpen(key)){
                activeProvider=juflowFallbackProvider;
                currentRoute=ApiFamily.CHAT_COMPLETIONS;
                usedFallback=true;
                primaryCircuitOpen=true;
                primaryFailureOutcome="previous_primary_failure_circuit_open";
            }
            Attempt latest=request(activeProvider,currentRoute,system,user,temperature,maxTokens,timeout,deadlineNanos,toolName);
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
                OPEN_PROVIDER_CIRCUITS.put(key,System.currentTimeMillis());
                activeProvider=juflowFallbackProvider;
                currentRoute=ApiFamily.CHAT_COMPLETIONS;
                usedFallback=true;
                Attempt alternate=request(activeProvider,currentRoute,system,user,temperature,maxTokens,timeout,deadlineNanos,toolName);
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
                    ("http_400".equals(latest.outcome)||"empty_or_unrecognized_output".equals(latest.outcome)
                        ||latest.outcome.startsWith("tool_"))){
                    currentRoute=ApiFamily.CHAT_COMPLETIONS;
                    Attempt alt=request(activeProvider,currentRoute,system,user,temperature,Math.max(384,maxTokens),timeout,deadlineNanos,toolName);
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
                if(!isRetryableOutcome(latest.outcome,preflightMode))break;

                String prevOutcome=latest.outcome;
                if("timeout".equals(prevOutcome)||"io_error".equals(prevOutcome)||prevOutcome.startsWith("http_5")||"http_429".equals(prevOutcome)){
                    try{
                        long backoff=calculateBackoffMillis(prevOutcome, attempts.size());
                        if(remainingMillis(deadlineNanos)<=backoff+1000L)break;
                        Thread.sleep(backoff);
                    }catch(InterruptedException ie){Thread.currentThread().interrupt();break;}
                }
                String retryUser=("timeout".equals(prevOutcome)||"io_error".equals(prevOutcome))
                    ? compactPromptForRetry(user) : user;
                if("output_truncated".equals(prevOutcome)){
                    retryUser=retryUser+"\n上一次回答在推理阶段就用完了长度上限，没有给出结果。请把内部推理压缩到几句话，"
                        +(toolName!=null?"然后立即调用工具“"+toolName+"”。":"然后直接说出你的发言。");
                }else if(toolName!=null){
                    retryUser=retryUser+"\n"+GameToolCalling.retryDirective(toolName,retryHint);
                }else if("invalid_schema_or_content".equals(prevOutcome) && retryHint!=null && !retryHint.isBlank()){
                    retryUser=retryUser+"\n"+retryHint;
                }else if("empty_or_unrecognized_output".equals(prevOutcome)){
                    retryUser=retryUser+"\n请直接给出简短、完整的最终自然语言回答，不要输出思考过程或留空。";
                }else if("timeout".equals(prevOutcome)){
                    retryUser=retryUser+"\n请直接给出最终简明自然语言结果，省略冗长推理。";
                }
                int retryTokens="output_truncated".equals(prevOutcome)
                    ? Math.min(MAX_OUTPUT_TOKENS_CAP,Math.max(1024,latest.maxTokensSent*2))
                    : "empty_or_unrecognized_output".equals(prevOutcome)
                    ? Math.max(896,maxTokens*3) : Math.max(512,maxTokens*2);
                int retryTimeout="timeout".equals(prevOutcome)
                    ? Math.min(60,timeout+6)
                    : "output_truncated".equals(prevOutcome) ? Math.min(60,timeout+10) : timeout;
                double retryTemp=temperature;
                Attempt retry=request(activeProvider,currentRoute,system,retryUser,retryTemp,retryTokens,retryTimeout,deadlineNanos,toolName);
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
            boolean seatOneNeedsFailover=!"success".equals(latest.outcome)
                && activeProvider==primaryProvider
                && seatOneFallbackProvider!=null
                && !preflightMode
                && allowProviderFallback
                && (failoverEligible(latest.outcome) || "http_429".equals(latest.outcome));
            if(seatOneNeedsFailover && remainingMillis(deadlineNanos)>1000L && !Thread.currentThread().isInterrupted()){
                primaryFailureOutcome=latest.outcome;
                activeProvider=seatOneFallbackProvider;
                currentRoute=family(seatOneFallbackProvider.model);
                usedFallback=true;
                Attempt fallbackAttempt=request(activeProvider,currentRoute,system,user,temperature,maxTokens,timeout,deadlineNanos,toolName);
                if("success".equals(fallbackAttempt.outcome) && validator!=null && !validator.test(fallbackAttempt.text))
                    fallbackAttempt.outcome="invalid_schema_or_content";
                if(fallbackAttempt.sent){
                    attempts.add(fallbackAttempt.details());
                    accountAttempt(activeProvider,fallbackAttempt);
                }else{
                    followupNotSentOutcome=fallbackAttempt.outcome;
                    followupBlockedByCostGuard="cost_budget_stop_or_usage_unknown".equals(fallbackAttempt.outcome);
                }
                latest=fallbackAttempt;
                if(!"success".equals(fallbackAttempt.outcome) && "http_429".equals(fallbackAttempt.outcome)
                    && currentRoute==ApiFamily.OPENAI_RESPONSES && remainingMillis(deadlineNanos)>1000L){
                    currentRoute=ApiFamily.CHAT_COMPLETIONS;
                    Attempt routeAlt=request(activeProvider,currentRoute,system,user,temperature,maxTokens,timeout,deadlineNanos,toolName);
                    if("success".equals(routeAlt.outcome) && validator!=null && !validator.test(routeAlt.text))
                        routeAlt.outcome="invalid_schema_or_content";
                    if(routeAlt.sent){
                        attempts.add(routeAlt.details());
                        accountAttempt(activeProvider,routeAlt);
                    }else{
                        followupNotSentOutcome=routeAlt.outcome;
                        followupBlockedByCostGuard="cost_budget_stop_or_usage_unknown".equals(routeAlt.outcome);
                    }
                    latest=routeAlt;
                }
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
        entry.put("native_tool_required",toolName!=null);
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
