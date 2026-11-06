package avalon;
import java.util.*;

/** New independent reviewer tests: one talk event per action, interjection, memory fallback. */
public final class InteractionTests {
  static int assertions=0;
  static void check(boolean condition,String label){assertions++;if(!condition)throw new AssertionError(label);}
  static void action(Game game,String name,Map<String,String> args){
    Map<String,Object> out=game.act(name,args);
    check(Boolean.TRUE.equals(out.get("ok")),name+" failed: "+out.get("error"));
  }
  static int number(Map<String,Object> s,String field){return ((Number)s.get(field)).intValue();}
  @SuppressWarnings("unchecked") public static void main(String[] args){
    Game g=new Game();
    action(g,"START",Map.of());action(g,"DRAW",Map.of("slot","0"));action(g,"CONTINUE",Map.of());
    Map<String,Object> state=g.state();
    check(number(state,"speakingRemaining")==5,"Five queued bots");
    check(((List<?>)state.get("messages")).isEmpty(),"No parallel precomputed speeches");
    int first=number(state,"nextSpeaker");
    check(first>=2&&first<=6,"First speaker valid");
    action(g,"NEXT_SPEAKER",Map.of());
    state=g.state();
    check(number(state,"speakingRemaining")==4,"One speaker consumed");
    check(((List<?>)state.get("messages")).size()==1,"One actual utterance per turn");
    action(g,"SAY",Map.of("text","我想知道刚才判断是基于哪些公开证据。"));
    state=g.state();
    check(number(state,"speakingRemaining")==4,"Human interjection does not consume bot turn");
    check(((List<?>)state.get("messages")).size()==2,"Human speech stored alone");
    action(g,"NEXT_SPEAKER",Map.of());
    check(((List<?>)g.state().get("messages")).size()==3,"Bot follows human interjection");
    int last=number(g.state(),"lastSpeaker");
    action(g,"REPLY",Map.of("target",String.valueOf(first)));
    check(number(g.state(),"lastSpeaker")==first,"Targeted rebuttal goes to requested AI");
    check(((List<?>)g.state().get("messages")).size()==4,"Rebuttal adds exactly one message");
    for(int i=0;i<2;i++)action(g,"REPLY",Map.of("target",String.valueOf(first)));
    check(Boolean.FALSE.equals(g.act("REPLY",Map.of("target",String.valueOf(first))).get("ok")),"Rebuttal rate cap");
    action(g,"SKIP_DISCUSSION",Map.of());
    check(number(g.state(),"speakingRemaining")==0,"Explicit skip ends queue");
    if(number(g.state(),"leader")==1)action(g,"PROPOSE",Map.of("team","1,2"));
    action(g,"OPEN_VOTE",Map.of());action(g,"VOTE",Map.of("approve","true"));
    state=g.state();
    List<Map<String,Object>> votes=(List<Map<String,Object>>)state.get("voteHistory");
    check(votes.size()==1,"Vote event recorded");
    check(((Map<?,?>)votes.get(0).get("votes")).size()==6,"All six revealed ballot choices retained");
    List<String> timeline=(List<String>)state.get("timeline");
    check(timeline.stream().anyMatch(x->x.contains("公开票型")),"Ballot record preserved in public context");
    check(!state.containsKey("roleBySeat")&&!state.containsKey("bots"),"API state has no hidden roles");
    List<String> sample=new ArrayList<>();
    sample.add("一号的第一句话");
    for(int i=1;i<=100;i++)sample.add("公开事实"+i+"；"+"测试文本".repeat(50));
    String complete=PublicMemory.render(sample,100000);
    check(complete.contains("一号的第一句话")&&complete.contains("公开事实100"),"Full history without truncation under budget");
    String compact=PublicMemory.render(sample,4000);
    check(compact.contains("公开事实100")&&compact.contains("公开记录过长"),"Overflow retains latest public evidence");
    System.out.println("PASS InteractionTests: "+assertions+" assertions; sequential interjection, replies, public ballots, privacy, context budgeting");
  }
}
