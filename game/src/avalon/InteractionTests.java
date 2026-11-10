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
  static boolean ok(Game game,String name,Map<String,String> args){return Boolean.TRUE.equals(game.act(name,args).get("ok"));}
  static void setLeader(Game g,int seat){
    try{var f=Game.class.getDeclaredField("leader");f.setAccessible(true);f.set(g,seat);}
    catch(ReflectiveOperationException e){throw new AssertionError(e);}
  }
  @SuppressWarnings("unchecked") public static void main(String[] args){
    Game g=new Game();
    action(g,"START",Map.of());action(g,"DRAW",Map.of("slot","0"));
    setLeader(g,3);action(g,"CONTINUE",Map.of());
    Map<String,Object> state=g.state();
    // Leader #3 announces first; then #4,#5,#6,#1(human),#2, and the leader #3 speaks last.
    check(((List<?>)state.get("team")).size()==2,"AI leader announced a team first");
    check(number(state,"speakingRemaining")==6,"All six seats queued, the human included");
    check(number(state,"nextSpeaker")==4,"Clockwise from the leader's left");
    check(((List<?>)state.get("messages")).isEmpty(),"No parallel precomputed speeches");
    check(!ok(g,"SAY",Map.of("text","我先插一句。")),"Human cannot speak out of turn");
    check(!ok(g,"SKIP_DISCUSSION",Map.of()),"Nobody can skip the others");
    check(!ok(g,"REPLY",Map.of("target","4")),"No forced AI replies");
    for(int i=0;i<3;i++)action(g,"NEXT_SPEAKER",Map.of());
    state=g.state();
    check(Boolean.TRUE.equals(state.get("humanTurn"))&&number(state,"nextSpeaker")==1,"Human's clockwise turn");
    check(!ok(g,"NEXT_SPEAKER",Map.of()),"AIs wait while it is the human's turn");
    check(!ok(g,"SAY",Map.of("text","太长".repeat(SpeechGuard.SPEECH_MAX))),"Bubble length cap applies to the human");
    // Calling out #4, who already spoke, earns #4 one reply after the main round.
    action(g,"SAY",Map.of("text","#4 你刚才说的我不太信，为啥非要换人？"));
    check(((List<?>)g.state().get("messages")).size()==4,"Human speech stored once");
    action(g,"NEXT_SPEAKER",Map.of());
    action(g,"NEXT_SPEAKER",Map.of());
    state=g.state();
    check("REPLY".equals(state.get("speakingStage")),"Reply round opens after the main round");
    Set<Integer> repliers=new HashSet<>();
    while(number(g.state(),"speakingRemaining")>0){
      Map<String,Object> now=g.state();
      repliers.add(number(now,"nextSpeaker"));
      check(!String.valueOf(now.get("replyTrigger")).isBlank(),"Each reply turn carries its call-out");
      if(Boolean.TRUE.equals(now.get("humanTurn")))action(g,"PASS",Map.of());
      else action(g,"NEXT_SPEAKER",Map.of());
    }
    check(repliers.contains(4),"The called-out player replies");
    check(repliers.size()<=Game.MAX_REPLIES_PER_NOMINATION,"Reply cap");
    check("DONE".equals(g.state().get("speakingStage")),"Discussion complete");
    check(((List<?>)g.state().get("messages")).size()<=6+Game.MAX_REPLIES_PER_NOMINATION,"Reply cap respected");
    action(g,"OPEN_VOTE",Map.of());action(g,"VOTE",Map.of("approve","true"));
    state=g.state();
    List<Map<String,Object>> votes=(List<Map<String,Object>>)state.get("voteHistory");
    check(votes.size()==1,"Vote event recorded");
    check(((Map<?,?>)votes.get(0).get("votes")).size()==6,"All six revealed ballot choices retained");
    List<String> timeline=(List<String>)state.get("timeline");
    check(timeline.stream().anyMatch(x->x.contains("公开票型")),"Ballot record preserved in public context");
    check(!state.containsKey("roleBySeat")&&!state.containsKey("bots"),"API state has no hidden roles");
    check(Game.calledOutSeat("这车 #2、#3 我没意见。",1)==0,"Listing names is not a call-out");
    check(Game.calledOutSeat("#5 你凭啥带 #2？",1)==5,"First seat in a question is called out");
    check(Game.calledOutSeat("我完全赞成 #2 的看法，但 #5 你上一轮为啥投反对票？",1)==5,"Praise clause does not steal call-out from question clause");
    check(Game.calledOutSeats("#2 和 #5 你们俩刚才的话完全对不上，解释一下？",1).equals(List.of(2,5)),"Multi-seat call-out extracts both seats");
    check(!SpeechGuard.tooLong("<think>"+"思考过程".repeat(30)+"</think>#3 赵晨兴：这车我赞成，#2上一轮配合挺稳的。"),"tooLong strips <think> and speaker prefix before measuring");
    List<String> sample=new ArrayList<>();
    sample.add("一号的第一句话");
    for(int i=1;i<=100;i++)sample.add("公开事实"+i+"；"+"测试文本".repeat(50));
    String complete=PublicMemory.render(sample,100000);
    check(complete.contains("一号的第一句话")&&complete.contains("公开事实100"),"Full history without truncation under budget");
    String compact=PublicMemory.render(sample,4000);
    check(compact.contains("公开事实100")&&compact.contains("公开记录过长"),"Overflow retains latest public evidence");
    System.out.println("PASS InteractionTests: "+assertions+" assertions; clockwise turns incl. human, reply round, no skipping, public ballots, privacy, context budgeting");
  }
}
