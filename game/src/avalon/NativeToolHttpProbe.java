package avalon;

import java.util.Map;

/** One process per local HTTP fixture, with a synthetic credential and no paid provider. */
public final class NativeToolHttpProbe {
    public static void main(String[] args){
        if(args.length!=3)throw new IllegalArgumentException("model|default tool expected_success");
        ModelGateway gateway="default".equals(args[0])?new ModelGateway(1):new ModelGateway(1,args[0]);
        String response=gateway.completeToolValid(GameToolCalling.actionDirective(args[1]),
            "Submit one legal action for this native-tool protocol probe.",0.1,128,
            s->Json.extractObject(s)!=null,"参数必须符合工具定义。",args[1]);
        boolean success=response!=null && GameToolCalling.validArguments(args[1],Json.extractObject(response));
        boolean expected=Boolean.parseBoolean(args[2]);
        if(success!=expected)throw new AssertionError("Expected "+expected+" got "+success
            +" outcome "+gateway.lastOutcome);
        System.out.println("HTTP_TOOL_PROBE_PASS model="+args[0]+" success="+success+" outcome="+gateway.lastOutcome);
    }
}
