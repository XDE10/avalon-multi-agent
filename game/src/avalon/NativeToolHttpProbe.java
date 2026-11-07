package avalon;

import java.util.Map;

/** One process per local HTTP fixture, with a synthetic credential and no paid provider. */
public final class NativeToolHttpProbe {
    public static void main(String[] args){
        if(args.length!=3)throw new IllegalArgumentException("model tool expected_success");
        ModelGateway gateway=new ModelGateway(1,args[0]);
        String response=gateway.completeToolValid("Only call the requested game tool.",
            "Vote on team [1,2].",0.1,128,
            s->Json.extractObject(s)!=null,"Return a valid tool call.",args[1]);
        boolean success=response!=null && GameToolCalling.validArguments(args[1],Json.extractObject(response));
        boolean expected=Boolean.parseBoolean(args[2]);
        if(success!=expected)throw new AssertionError("Expected "+expected+" got "+success
            +" outcome "+gateway.lastOutcome);
        System.out.println("HTTP_TOOL_PROBE_PASS model="+args[0]+" success="+success+" outcome="+gateway.lastOutcome);
    }
}
