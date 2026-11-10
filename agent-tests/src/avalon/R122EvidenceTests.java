package avalon;
import java.util.*;
import java.lang.reflect.Field;
/** Offline R12.2 evidence, isolation, post-discussion review regression. */
public final class R122EvidenceTests {
    private static int n=0;
    private static void check(boolean ok,String msg){n++;if(!ok)throw new AssertionError(msg);}
    private static Map<String,Object> act(Game game,String type,Map<String,String> args){
        Map<String,Object> r=game.act(type,args);
        check(Boolean.TRUE.equals(r.get("ok")),type+" -> "+r.get("error"));
        return game.state();
    }
    private static void leader(Game g,int id){
        try{Field f=Game.class.getDeclaredField("leader");f.setAccessible(true);f.setInt(g,id);}
        catch(Exception e){throw new AssertionError(e);}
    }
    static void evidence(){
        PublicEvidenceLedger l=new PublicEvidenceLedger();
        l.proposal(4,1,1,List.of(1,2,6),false);
        l.claim(4,1,4,"第4轮#4参与了失败任务。");
        check(l.questTeam(4).isEmpty(),"Chat did not invent mission");
        check(!l.render().contains("#4参与"),"Claims excluded from authority");
        l.ballot(4,1,1,List.of(1,2,6),Map.of(1,true,2,false,3,true,4,true,5,false,6,true),true);
        l.quest(4,List.of(1,2,6),1);
        check(l.questTeam(4).equals(List.of(1,2,6)),"True mission team [1,2,6]");
        check(l.render().contains("第4轮实际执行任务成员=[1, 2, 6]"),"Correct authority text");
        check(!SpeechFactVerifier.contradictions("第4轮#4参与了任务。",l).isEmpty(),"Catch invalid member");
        check(SpeechFactVerifier.contradictions("第4轮#4没有参与任务。",l).isEmpty(),"Do not block accurate denial");
        check(SpeechFactVerifier.contradictions("第4轮#4参与任务吗？",l).isEmpty(),"Questions not assertions");
        check(SpeechFactVerifier.contradictions("第5轮#4参与任务。",l).isEmpty(),"No future assertion");
        check(SpeechFactVerifier.statedVote("我赞成这队。")==1,"Public support");
        check(SpeechFactVerifier.statedVote("我反对这队。")==-1,"Public opposition");
        check(SpeechFactVerifier.statedVote("这队需要证据。")==0,"Neutral");
        check(l.snapshot().stream().anyMatch(e->"PLAYER_CLAIM".equals(e.get("kind"))&&Boolean.FALSE.equals(e.get("authoritative"))),"Claim marked nonauthoritative");
        check(!l.render().contains("MERLIN"),"No private roles");
    }
    static void beliefs(){
        AgentBeliefState x=new AgentBeliefState(2,"SERVANT_1",List.of());
        AgentBeliefState y=new AgentBeliefState(3,"SERVANT_2",List.of());
        x.quest(4,List.of(1,2,6),1);
        check(x.scoreSnapshot().get(6)>y.scoreSnapshot().get(6),"No shared beliefs");
        y.quest(4,List.of(1,2,6),0);
        check(y.scoreSnapshot().get(6)<0,"Independent evidence");
        check(x.digest().contains("第4轮任务失败"),"Reasons tracked");
        AgentBeliefState merlin=new AgentBeliefState(1,"MERLIN",List.of(5,6));
        check(merlin.digest().contains("[5, 6]"),"Private knowledge within own prompt only");
        check(!x.digest().contains("[5, 6]"),"Other agent has no private intel");
    }
    static void game(){
        Game g=new Game();
        act(g,"START",Map.of());act(g,"DRAW",Map.of("slot","0"));
        leader(g,1);act(g,"CONTINUE",Map.of());
        check(!Boolean.TRUE.equals(g.act("OPEN_VOTE",Map.of()).get("ok")),"No blind proposal");
        check(Boolean.TRUE.equals(g.state().get("awaitingProposal")),"Human leader must announce first");
        check(!Boolean.TRUE.equals(g.act("NEXT_SPEAKER",Map.of()).get("ok")),"No speeches before the proposal");
        act(g,"PROPOSE",Map.of("team","1,2"));
        check(!Boolean.TRUE.equals(g.act("PROPOSE",Map.of("team","1,3")).get("ok")),"No revision while others are speaking");
        check(!Boolean.TRUE.equals(g.act("OPEN_VOTE",Map.of()).get("ok")),"Must finish discussion");
        talk(g);
        act(g,"PROPOSE",Map.of("team","1,3"));
        check(((Number)g.state().get("proposalRevisions")).intValue()==1,"Human revision at review");
        act(g,"OPEN_VOTE",Map.of());
        check(Boolean.TRUE.equals(g.state().get("proposalFinalized")),"Confirmed");
        check("VOTE".equals(g.state().get("phase")),"Ballot phase");
        check(g.state().get("votes").equals(Map.of()),"No premature vote disclosure");
        check(!String.valueOf(g.state().get("publicFacts")).contains("已公开票型"),"No early result");
        act(g,"VOTE",Map.of("approve","true"));
        check(String.valueOf(g.state().get("publicFacts")).contains("已公开票型"),"Only after ballot reveal");
        act(g,"RESTART",Map.of());
        check(((List<?>)g.state().get("publicEvidence")).isEmpty(),"Restart clears ledger");
        Game ai=new Game();act(ai,"START",Map.of());act(ai,"DRAW",Map.of("slot","0"));
        leader(ai,2);act(ai,"CONTINUE",Map.of());
        check(((List<?>)ai.state().get("team")).size()==2,"AI draft");
        talk(ai);act(ai,"OPEN_VOTE",Map.of());
        check(((List<?>)ai.state().get("publicEvidence")).stream().anyMatch(e->e instanceof Map<?,?> m&&"TEAM_CONFIRMED".equals(m.get("kind"))),"AI actually reviews");
    }
    private static void talk(Game g){
        while(((Number)g.state().get("speakingRemaining")).intValue()>0){
            if(Boolean.TRUE.equals(g.state().get("humanTurn")))act(g,"PASS",Map.of());
            else act(g,"NEXT_SPEAKER",Map.of());
        }
    }
    public static void main(String[] args){evidence();beliefs();game();System.out.println("PASS R122EvidenceTests: "+n+" assertions");}
}
