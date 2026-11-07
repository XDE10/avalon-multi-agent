package avalon;

import java.util.Map;

/** Offline-only two-seat provider failover harness. All HTTP targets must be local mocks. */
public final class JuflowFallbackHarness {
    private static String call(int seat) {
        ModelGateway gateway=new ModelGateway(seat);
        return gateway.completeToolValid(
            "你正在测试阿瓦隆原生工具调用。必须调用 propose_team。",
            "请调用 propose_team，参数 team=[2,3]。",
            0.0,160,
            candidate->{
                Map<?,?> parsed=Json.extractObject(candidate);
                return parsed!=null && GameToolCalling.validArguments(GameToolCalling.PROPOSE,parsed)
                    && java.util.List.of(2,3).equals(Json.extractSeatList(parsed,"team"));
            },
            "必须调用 propose_team 并提交 team=[2,3]。",
            GameToolCalling.PROPOSE);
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
