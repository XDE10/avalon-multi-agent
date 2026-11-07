package avalon;

import java.util.Map;

/** Offline-only two-seat provider failover harness. All HTTP targets must be local mocks. */
public final class JuflowFallbackHarness {
    private static String call(int seat) {
        ModelGateway gateway=new ModelGateway(seat);
        if(!gateway.fallbackRequested() || !gateway.fallbackEnabled())
            throw new IllegalStateException("Juflow fallback must be explicitly enabled and configured for seat "+seat);
        String result=gateway.completeToolValid(
            GameToolCalling.actionDirective(GameToolCalling.PROPOSE),
            "请提交一支预检队伍，席位必须为 #2 和 #3。",
            0.0,160,
            candidate->{
                Map<?,?> parsed=Json.extractObject(candidate);
                return parsed!=null && GameToolCalling.validArguments(GameToolCalling.PROPOSE,parsed)
                    && java.util.List.of(2,3).equals(Json.extractSeatList(parsed,"team"));
            },
            "team 必须恰好为 [2,3]。",
            GameToolCalling.PROPOSE);
        if(result==null) return null;
        if(!"juflow".equals(gateway.activeProviderId))
            throw new AssertionError("Expected actual Juflow failover for seat "+seat+", got "+gateway.activeProviderId);
        return result;
    }
    public static void main(String[] args) {
        String seat2=call(2);
        if(seat2==null)throw new AssertionError("seat 2 did not recover through Juflow");
        System.out.println("SEAT2_FALLBACK_OK");
        String seat6=call(6);
        if(seat6==null)throw new AssertionError("seat 6 did not use the shared Juflow circuit");
        System.out.println("SEAT6_FALLBACK_OK");
    }
}
