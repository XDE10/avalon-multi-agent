package avalon;

import java.util.Map;

/** Verifies writing the same logical fallback twice is idempotent. */
public final class R121AuditHarness {
    public static void main(String[] ignored){
        AuditLog.game(42);
        AuditLog.withinAction("r121_same_action",()->{
            AuditLog.record(Map.of("kind","model_validation_failure","seat",2,"reason","invalid_json"));
            AuditLog.record(Map.of("kind","agent_fallback","seat",2,"reason","future_timeout"));
            AuditLog.record(Map.of("kind","agent_fallback","seat",2,"reason","invalid_team"));
            return true;
        });
    }
}
