package avalon;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Offline-only gateway test driver. Uses a local mock endpoint and a dummy API token. */
public final class R121GatewayHarness {
    public static void main(String[] args) {
        String mode=args.length>0?args[0]:"usage";
        long budgetMs=args.length>1?Long.parseLong(args[1]):10000L;
        long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(budgetMs);
        long start=System.nanoTime();
        if("invalid_vote".equals(mode)){
            BotAgent bot=new BotAgent(2,"SERVANT_1",List.of(),27);
            boolean result=ModelGateway.withinDeadline(end,
                ()->bot.vote(List.of(2,3),1,1,1,List.of("第1轮开始。")));
            System.out.println("RESULT="+result);
        }else{
            ModelGateway gateway=new ModelGateway(2);
            String output=ModelGateway.withinDeadline(end,
                ()->gateway.completeValid("Return a JSON action.",
                    "只输出 {\"approve\":true} 或 {\"approve\":false}",0.1,384,
                    candidate -> {
                        Map<?,?> m=Json.extractObject(candidate);
                        return m!=null && Json.extractBoolean(m,"approve","赞成","反对")!=null;
                    },"请输出有效 approve 布尔值。"));
            System.out.println("RESULT="+(output==null?"NULL":"VALID"));
        }
        System.out.println("ELAPSED_MS="+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
    }
}
