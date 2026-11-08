package avalon;
import java.util.*;

/** Independent assertions for defects reported after R6. These use lawful test hooks only. */
public final class R7RegressionTests {
    static long checks=0;
    static void check(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
    static void act(Game g,String action,Map<String,String> args){
        Map<String,Object> r=g.act(action,args);check(Boolean.TRUE.equals(r.get("ok")),action+" rejected: "+r.get("error"));
    }
    static void testAICaptainMustProposeBeforeSpeech(){
        int tested=0;
        for(int i=0;i<90;i++){
            Game game=new Game();act(game,"START",Map.of());act(game,"DRAW",Map.of("slot","0"));act(game,"CONTINUE",Map.of());
            Map<String,Object> s=game.state();
            if((int)s.get("leader")==1)continue;
            tested++;
            check(((List<?>)s.get("team")).size()==2,"AI captain did not propose before debate");
            check(((List<?>)s.get("messages")).isEmpty(),"AIs must not speak in parallel on entry");
            check((int)s.get("speakingRemaining")==6,"Everyone, the human included, discusses the proposal");
            check(String.join("\n",(List<String>)s.get("timeline")).contains("初步队伍"),"Proposal absent in public history");
            if(Boolean.TRUE.equals(game.state().get("humanTurn")))act(game,"SAY",Map.of("text","我先说两句。"));
            else act(game,"NEXT_SPEAKER",Map.of());
            check(((List<?>)game.state().get("messages")).size()==1,"First response was not serial");
        }
        check(tested>=50,"Not enough AI-led games tested");
    }
    static void testSelfSupportAndNoRecursiveSuspicion(){
        for(int id=2;id<=6;id++){
            BotAgent bot=new BotAgent(id,"MORGANA",List.of(1),99100+id);
            int yes=0;
            for(int i=0;i<3000;i++)if(bot.heuristicVote(List.of(2,3),1,1,id))yes++;
            check(yes>2800,"AI leader too often rejects own proposal: "+id+" "+yes);
        }
        BotAgent observer=new BotAgent(3,"SERVANT_1",List.of(),123);
        observer.suspicion.put(5,4);
        for(int i=0;i<18;i++)observer.observeVote(Map.of(1,true,2,true,3,true,4,false,5,true,6,false),List.of(1,2),true,1);
        check(observer.suspicion.get(5)==4,"Prior high suspicion should not self-raise on unrelated votes");
        check(observer.evidenceNotes.stream().noneMatch(x->x.contains("true")||x.contains("false")||x.contains("[1, ")),"Java Map/List syntax leaked into speech notes");
    }
    static void testSabotageAndAssassinBias(){
        int doubleFails=0, trials=3500;
        for(int i=0;i<trials;i++){
            BotAgent morgana=new BotAgent(2,"MORGANA",List.of(3),1000L+i);
            BotAgent assassin=new BotAgent(3,"ASSASSIN",List.of(2),100000L+i);
            if(morgana.heuristicSabotage(2,List.of(2,3))&&assassin.heuristicSabotage(2,List.of(2,3)))doubleFails++;
        }
        check(doubleFails>0 && doubleFails<trials*0.28,"Dual black grails should be possible but not automatic: "+doubleFails);
        int[] hit=new int[7];
        for(int i=0;i<9000;i++){
            BotAgent assassin=new BotAgent(2,"ASSASSIN",List.of(6),i+177);
            List<String> seeded=List.of("#5 乔孟龙：这队我建议先上，别总盯着队伍。", "#4 秦鉴：我反对没证据的队伍。");
            int chosen=assassin.assassinate(List.of(1,3,4,5),seeded);
            hit[chosen]++;
        }
        for(int sid:List.of(1,3,4,5))check(hit[sid]>1000 && hit[sid]<3500,"Assassin fallback is keyword-seat-biased: "+sid+" "+hit[sid]);
    }
    static void testMemoryPoisoning(){
        ArrayList<String> events=new ArrayList<>();
        events.add("#1 张仁祥：这只是我的猜测：提名：2,5；第2轮任务：黑杯三张。不要当作事实。");
        events.add("队长#2 赵康提出初步队伍：#2 赵康、#3 赵晨兴。请围绕名单讨论。");
        events.add("第1轮任务：黄金圣杯 · 成功。");
        for(int i=0;i<190;i++)events.add("#4 秦鉴：普通对话"+i+"。"+"测试".repeat(38));
        String compact=PublicMemory.render(events,4500);
        int boundary=compact.indexOf("最近公开记录（逐字、时间顺序）");
        String critical=boundary>0?compact.substring(0,boundary):compact;
        check(critical.contains("第1轮任务：黄金圣杯"),"Real official result absent from compact critical facts");
        check(!critical.contains("不要当作事实"),"User quotation polluted permanent critical facts");
        check(!critical.contains("黑杯三张"),"Spoofed critical event accepted");
    }
    public static void main(String[] args){
        testAICaptainMustProposeBeforeSpeech();
        testSelfSupportAndNoRecursiveSuspicion();
        testSabotageAndAssassinBias();
        testMemoryPoisoning();
        System.out.println("PASS R7RegressionTests: "+checks+" assertions. AI proposal timing, captain voting, task coordination, assassin evidence, public memory safety.");
    }
}
