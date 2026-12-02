package avalon;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
/**
 * Official-provider six-seat probe. Recoverable model-specific HTTP 400/404/empty
 * responses can switch to an inexpensive supported alternative. No game starts
 * unless all SIX seats have returned usable text. Seats #2 and #6 may share DeepSeek
 * while retaining separate sessions, contexts and roles.
 * Selected assignments are exported for the subsequent separate JVM.
 */
public final class GoPreflight {
    static List<String> backup(int seat) {
        return switch(seat) {
            case 1 -> List.of("gpt-5.4-nano","beam-free");
            case 2 -> List.of();
            case 3 -> List.of();
            case 4 -> List.of();
            case 5 -> List.of("beam-free");
            case 6 -> List.of("beam-free");
            default -> List.of();
        };
    }
    private static boolean isFreeModel(String model) {
        return model.endsWith("-free") || model.equals("beam-free");
    }
    private static boolean paidFallbackAllowed() {
        return "1".equals(System.getenv().getOrDefault("AVALON_ALLOW_PAID_MODEL_FALLBACK","0"));
    }
    static boolean recoverable(String code) {
        return code.startsWith("tool_") || code.equals("invalid_schema_or_content")
            || code.equals("http_400") || code.equals("http_404")
            || code.equals("empty_or_unrecognized_output") || code.equals("invalid_json_response")
            || code.equals("unrecognized_response") || code.equals("parse_or_protocol_error");
    }
    public static void main(String[] args) {
        if(!"opencode_go".equalsIgnoreCase(System.getenv().getOrDefault("AVALON_PROVIDER",""))) {
            System.err.println("FAIL: set AVALON_PROVIDER=opencode_go");System.exit(2);
        }
        if(System.getenv().getOrDefault("OPENCODE_GO_API_KEY", "").isBlank()) {
            System.err.println("FAIL: OPENCODE_GO_API_KEY is not configured in this process");System.exit(2);
        }
        boolean fallbackEnabledByConfig="1".equals(System.getenv().getOrDefault("AVALON_DEEPSEEK_FALLBACK_ENABLED","0"));
        boolean fallbackRequested=fallbackEnabledByConfig &&
            (System.getenv().getOrDefault("AVALON_SEAT_2_MODEL",ModelGateway.defaultModel(2)).toLowerCase(Locale.ROOT).contains("deepseek")
             || System.getenv().getOrDefault("AVALON_SEAT_6_MODEL",ModelGateway.defaultModel(6)).toLowerCase(Locale.ROOT).contains("deepseek"));
        if(fallbackRequested && System.getenv().getOrDefault("JUFLOW_API_KEY","").isBlank()){
            System.err.println("FAIL: JUFLOW_API_KEY is required when DeepSeek Juflow fallback is enabled.");
            System.exit(2);
        }
        if(fallbackRequested && ModelGateway.costGuardEnabled()
            && !ModelGateway.juflowCostRatesConfigured()){
            System.err.println("FAIL: configure JUFLOW_INPUT_USD_PER_MILLION and JUFLOW_OUTPUT_USD_PER_MILLION from the Juflow model pricing page before enabling the USD cost stop guard.");
            System.exit(2);
        }
        boolean ok=true;
        int first=("script".equalsIgnoreCase(System.getenv().getOrDefault("AVALON_SEAT1_MODE","model"))?2:1);
        HashSet<String> used=new HashSet<>();
        LinkedHashMap<Integer,String> chosen=new LinkedHashMap<>();
        boolean juflowToolProbeDone=false;
        for(int seat=first;seat<=6;seat++) {
            // Explicit caller overrides remain authoritative; never silently replace them.
            String override=System.getenv("AVALON_SEAT_"+seat+"_MODEL");
            List<String> candidates=new ArrayList<>();
            candidates.add(override!=null&&!override.isBlank()?override:ModelGateway.defaultModel(seat));
            if(override==null || override.isBlank()) candidates.addAll(backup(seat));
            boolean seatOk=false;
            String primary=candidates.get(0);
            for(String candidate:candidates) {
                if(seat==4 && isFreeModel(candidate)) {
                    System.err.printf("FAIL seat 4: free model %s is disabled; use paid glm-5.3-flash.%n",candidate);
                    break;
                }
                if(!candidate.equals(primary) && !isFreeModel(candidate) && !paidFallbackAllowed()) {
                    System.err.printf("SKIP seat %d paid fallback %s: set AVALON_ALLOW_PAID_MODEL_FALLBACK=1 to opt in%n",seat,candidate);
                    continue;
                }
                // Explicit exceptions requested by user: seats #2 and #6 share DeepSeek V4.1 Flash,
                // and seats #3 and #4 share GLM-5.3-Flash. No other duplicated model is allowed.
                boolean sharedDeepSeek = seat==6 && candidate.equals("deepseek-v4.1-flash") &&
                    candidate.equals(chosen.get(2));
                boolean sharedGlm = seat==4 && candidate.equals("glm-5.3-flash") &&
                    candidate.equals(chosen.get(3));
                if(used.contains(candidate) && !sharedDeepSeek && !sharedGlm) {
                    System.err.printf("SKIP seat %d alternative %s: already used by another seat%n",seat,candidate);
                    continue;
                }
                ModelGateway gateway=new ModelGateway(seat,candidate);
                if(!gateway.officialEndpoint() && !"1".equals(System.getenv("AVALON_ALLOW_TEST_ENDPOINT"))) {
                    System.err.printf("FAIL seat %d: nonofficial endpoint; refusing live validation%n",seat);
                    System.exit(4);
                }
                String reply=gateway.complete("You are testing API connectivity. Reply briefly.","请只回复 OK。",0.0,512);
                if(reply!=null && !reply.isBlank()) {
                    // A configured stop budget requires provider-reported usage before
                    // a successful probe can be admitted to the billable live-game phase.
                    if(ModelGateway.costGuardEnabled() && !gateway.lastUsageComplete) {
                        System.err.printf("FAIL seat %d model %s outcome=usage_unknown_after_success (see private audit JSONL)%n",seat,candidate);
                        ok=false;
                        break;
                    }
                    String nativeToolProbe=gateway.completeToolValid(
                        GameToolCalling.actionDirective(GameToolCalling.PROPOSE),
                        "请提交一支预检队伍，任意选择两个不同合法席位。",
                        0.0,160,
                        value->{
                            Map<?,?> parsed=Json.extractObject(value);
                            if(parsed==null || !GameToolCalling.validArguments(GameToolCalling.PROPOSE,parsed))return false;
                            List<Integer> team=Json.extractSeatList(parsed,"team");
                            return team!=null && team.size()==2;
                        },
                        "team 必须包含两个不同合法席位。",
                        GameToolCalling.PROPOSE);
                    if(nativeToolProbe==null){
                        System.err.printf("FAIL seat %d model %s native Tool Calling outcome=%s (see private audit JSONL)%n",
                            seat,candidate,gateway.lastOutcome);
                        if(!recoverable(gateway.lastOutcome))break;
                        System.err.printf("SWITCH seat %d: trying an alternate model with native Tool Calling%n",seat);
                        continue;
                    }
                    if(ModelGateway.costGuardEnabled() && !gateway.lastUsageComplete){
                        System.err.printf("FAIL seat %d model %s native_tool_usage_unknown; cost-safe preflight refuses live games%n",
                            seat,candidate);
                        ok=false;break;
                    }
                    if("juflow".equals(gateway.activeProviderId))juflowToolProbeDone=true;
                    if(gateway.fallbackRequested() && !juflowToolProbeDone){
                        if(!gateway.fallbackEnabled()){
                            System.err.println("FAIL: Juflow fallback was requested but its key or endpoint configuration is invalid.");
                            ok=false;break;
                        }
                        String toolProbe=gateway.completeJuflowToolValid(
                            GameToolCalling.actionDirective(GameToolCalling.PROPOSE),
                            "请提交一支预检队伍，任意选择两个不同合法席位。",
                            0.0,160,
                            value->{
                                Map<?,?> parsed=Json.extractObject(value);
                                if(parsed==null || !GameToolCalling.validArguments(GameToolCalling.PROPOSE,parsed))return false;
                                List<Integer> team=Json.extractSeatList(parsed,"team");
                                return team!=null && team.size()==2;
                            },
                            "team 必须包含两个不同合法席位。",
                            GameToolCalling.PROPOSE);
                        if(toolProbe==null){
                            System.err.printf("FAIL: Juflow DeepSeek fallback native Tool Calling failed outcome=%s%n",gateway.lastOutcome);
                            ok=false;break;
                        }
                        if(ModelGateway.costGuardEnabled() && !gateway.lastUsageComplete){
                            System.err.println("FAIL: Juflow fallback tool probe did not report usage; cost-safe preflight refuses live games.");
                            ok=false;break;
                        }
                        System.out.println("OK Juflow DeepSeek fallback (native propose_team Tool Calling and usage verified)");
                        juflowToolProbeDone=true;
                    }
                    used.add(candidate);chosen.put(seat,candidate);seatOk=true;
                    System.out.printf("OK seat %d model %s (text + native Tool Calling verified)%n",seat,candidate);
                    break;
                }
                System.err.printf("FAIL seat %d model %s outcome=%s (see private audit JSONL)%n",seat,candidate,gateway.lastOutcome);
                if(!recoverable(gateway.lastOutcome)) break;
                System.err.printf("SWITCH seat %d: trying an alternate supported model%n",seat);
            }
            if(!seatOk) ok=false;
        }
        // A failed candidate can still have incurred an unpriced/unknown HTTP attempt.
        // The preflight runs in a separate JVM from the game, so carry this safety
        // decision here instead of silently resetting the static cost state at launch.
        if(ModelGateway.costGuardEnabled() && ModelGateway.hasUnknownUsage()) {
            System.err.println("FAIL: at least one preflight HTTP attempt had unknown usage; configured cost stop guard refuses to start live games.");
            ok=false;
        }
        if(!ok) {
            System.err.println("PREFLIGHT_FAILED: remaining seats were checked where safe; no live games were started.");
            System.exit(3);
        }
        String dest=System.getenv("AVALON_EFFECTIVE_MODELS_FILE");
        if(dest!=null && !dest.isBlank()) {
            try {
                Path path=Path.of(dest).toAbsolutePath();
                if(path.getParent()!=null)Files.createDirectories(path.getParent());
                StringBuilder result=new StringBuilder();
                for(var row:chosen.entrySet()) {
                    if(!row.getValue().matches("[a-z0-9][a-z0-9.-]{1,70}"))
                        throw new IllegalArgumentException("unsafe model ID");
                    result.append("AVALON_SEAT_").append(row.getKey()).append("_MODEL=").append(row.getValue()).append('\n');
                }
                Files.writeString(path,result.toString(),StandardCharsets.UTF_8);
            }catch(Exception e) {
                System.err.println("FAIL: cannot persist model choices: "+e.getClass().getSimpleName());System.exit(5);
            }
        }
        String costDest=System.getenv("AVALON_PREFLIGHT_COST_FILE");
        if(costDest!=null && !costDest.isBlank()) {
            try {
                Path path=Path.of(costDest).toAbsolutePath();
                if(path.getParent()!=null)Files.createDirectories(path.getParent());
                String exactCost=java.math.BigDecimal.valueOf(ModelGateway.currentObservedCostUsd()).toPlainString();
                Files.writeString(path,exactCost+System.lineSeparator(),StandardCharsets.UTF_8);
            }catch(Exception e) {
                System.err.println("FAIL: cannot persist preflight cost: "+e.getClass().getSimpleName());System.exit(5);
            }
        }
        System.out.println("PREFLIGHT_PASS: all required seats passed text and native Tool Calling checks; DeepSeek seats 2/6 share the primary model; Juflow native-tool fallback was verified when enabled; assignments persisted");
    }
}
