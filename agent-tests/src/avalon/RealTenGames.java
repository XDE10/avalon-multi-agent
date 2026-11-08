package avalon;

import java.util.*;
import java.time.Duration;

/**
 * Unattended browser-free integration test. By default ALL SIX seats call six
 * different online models. Seat #1 is a model-controlled simulated player,
 * NOT the actual real person. Optional AVALON_SEAT1_MODE=script is a baseline.
 */
public final class RealTenGames {
    private static final String[] HUMAN_UTTERANCES={
        "我想先看清这次提名，不能只凭第一印象就信谁。",
        "上轮反对的理由是什么？请把判断依据说明白。",
        "投票可以暴露立场，但不能仅凭一票就认定身份。",
        "我倾向试一个能验证假设的队伍，先听大家的理由。",
        "有没有谁的观点和上一轮发生了变化？为什么？",
        "别急着定坏人，先把任务结果和票型对一下。"
    };
    private static final Random HUMAN_RANDOM=new Random(20261106);
    private static Map<String,Object> state(Map<String,Object> result){
        if(!Boolean.TRUE.equals(result.get("ok")))throw new IllegalStateException("Invalid action: "+result.get("error"));
        @SuppressWarnings("unchecked") Map<String,Object> state=(Map<String,Object>)result.get("state");
        return state;
    }
    private static Map<String,Object> run(Game game,Map<String,Object> previous,String action,Map<String,String> args,int gameIndex,int seq){
        Map<String,Object> after=state(game.act(action,args));
        int beforeTimeline=((List<?>)previous.get("timeline")).size();
        int beforeMessages=((List<?>)previous.get("messages")).size();
        List<?> allTimeline=(List<?>)after.get("timeline");
        List<?> allMessages=(List<?>)after.get("messages");
        LinkedHashMap<String,Object> row=new LinkedHashMap<>();
        row.put("kind","game_action");row.put("action",action);row.put("step",seq);
        // Human actions are scripted; do not pretend they are a real user.
        if(!args.isEmpty())row.put("human_args",args);
        row.put("from_phase",previous.get("phase"));row.put("to_phase",after.get("phase"));
        row.put("round",after.get("round"));row.put("attempt",after.get("attempt"));
        row.put("leader",after.get("leader"));row.put("team",after.get("team"));
        row.put("new_timeline",new ArrayList<>(allTimeline.subList(beforeTimeline,allTimeline.size())));
        row.put("new_messages",new ArrayList<>(allMessages.subList(beforeMessages,allMessages.size())));
        if("VOTE_REVEAL".equals(after.get("phase")))row.put("vote_reveal",after.get("votes"));
        if("QUEST_REVEAL".equals(after.get("phase")))row.put("quest_failures",after.get("questFails"));
        AuditLog.record(row);
        return after;
    }
    private static String makeTeam(Map<String,Object> s){
        int size=((Number)s.get("teamSize")).intValue();
        LinkedHashSet<Integer> picks=new LinkedHashSet<>();
        picks.add(1);
        List<Integer> candidates=new ArrayList<>(List.of(2,3,4,5,6));
        Collections.shuffle(candidates,HUMAN_RANDOM);
        for(int i:candidates)if(picks.size()<size)picks.add(i);
        return String.join(",",picks.stream().map(String::valueOf).toList());
    }
    private static String chooseAssassination(Map<String,Object> s){
        Set<Integer> invalid=new HashSet<>();invalid.add(1);
        Object raw=s.get("knownAllySeats");
        if(raw instanceof List<?> values)for(Object x:values)invalid.add(((Number)x).intValue());
        List<Integer> choices=new ArrayList<>();for(int i=2;i<=6;i++)if(!invalid.contains(i))choices.add(i);
        return String.valueOf(choices.get(HUMAN_RANDOM.nextInt(choices.size())));
    }
    private static String role(Map<String,Object> s){return String.valueOf(s.getOrDefault("selfRole","UNKNOWN"));}
    public static void main(String[] args){
        if(!"opencode_go".equalsIgnoreCase(System.getenv().getOrDefault("AVALON_PROVIDER",""))
            ||System.getenv().getOrDefault("OPENCODE_GO_API_KEY","").isBlank()){
            System.err.println("ERROR: real-game harness requires AVALON_PROVIDER=opencode_go and a local OPENCODE_GO_API_KEY environment variable.");
            System.exit(2);
        }
        boolean modelSeatOne=!"script".equalsIgnoreCase(System.getenv().getOrDefault("AVALON_SEAT1_MODE","model"));
        int games=Math.min(10,Math.max(1,Integer.parseInt(System.getenv().getOrDefault("AVALON_REAL_GAMES","10"))));
        int maxSteps=Integer.parseInt(System.getenv().getOrDefault("AVALON_GAME_STEP_LIMIT","300"));
        int finished=0;
        for(int g=1;g<=games;g++){
            AuditLog.game(g);
            Game engine=new Game();
            SeatOneModel seatOne=modelSeatOne?new SeatOneModel():null;
            Map<String,Object> s=engine.state();
            long started=System.nanoTime();
            int seq=0;
            boolean seatOneReviewed=false;
            String previousAttempt="";
            try{
                s=run(engine,s,"START",Map.of(),g,++seq);
                s=run(engine,s,"DRAW",Map.of("slot",String.valueOf((g-1)%6)),g,++seq);
                s=run(engine,s,"CONTINUE",Map.of(),g,++seq);
                String humanRole=role(s);
                if(modelSeatOne)seatOne.bind(s);
                AuditLog.record(Map.of("kind","game_start","human_role",humanRole,"simulated_human",true,
                    "seat_1_mode",modelSeatOne?"model":"script","seat_1_model",modelSeatOne?seatOne.model():"none"));
                while(!"FINISHED".equals(s.get("phase")) && seq<maxSteps){
                    String phase=String.valueOf(s.get("phase"));
                    String turn=s.get("round")+"/"+s.get("attempt");
                    if(!turn.equals(previousAttempt)){seatOneReviewed=false;previousAttempt=turn;}
                    if(phase.equals("DISCUSSION")){
                        int leaderSeat=((Number)s.get("leader")).intValue();
                        if(Boolean.TRUE.equals(s.get("awaitingProposal"))){
                            String fallbackTeam=makeTeam(s);
                            String selection=modelSeatOne?seatOne.propose(s):fallbackTeam;
                            s=run(engine,s,"PROPOSE",Map.of("team",selection),g,++seq);continue;
                        }
                        // The engine schedules seat #1 exactly like every other seat: once in the
                        // clockwise round, plus a reply turn only if someone called it out.
                        if(Boolean.TRUE.equals(s.get("humanTurn"))){
                            boolean reply="REPLY".equals(s.get("speakingStage"));
                            String line=modelSeatOne?(reply?seatOne.reply(s):seatOne.speak(s))
                                :HUMAN_UTTERANCES[(seq+g)%HUMAN_UTTERANCES.length];
                            s=run(engine,s,"SAY",Map.of("text",line),g,++seq);continue;
                        }
                        if(((Number)s.get("speakingRemaining")).intValue()>0){
                            s=run(engine,s,"NEXT_SPEAKER",Map.of(),g,++seq);continue;
                        }
                        if(modelSeatOne && leaderSeat==1 && !seatOneReviewed){
                            // Same post-discussion review an AI leader performs before the ballot.
                            seatOneReviewed=true;
                            BotAgent.ReviewResult review=seatOne.review(s);
                            String revised=String.join(",",review.team().stream().map(String::valueOf).toList());
                            if(!new HashSet<Object>(review.team()).equals(new HashSet<Object>((List<?>)s.get("team")))){
                                s=run(engine,s,"PROPOSE",Map.of("team",revised),g,++seq);
                            }
                            s=run(engine,s,"OPEN_VOTE",review.reason().isBlank()?Map.of():Map.of("reason",review.reason()),g,++seq);
                            continue;
                        }
                        s=run(engine,s,"OPEN_VOTE",Map.of(),g,++seq);continue;
                    }
                    if(phase.equals("VOTE")){
                        @SuppressWarnings("unchecked") List<Integer> team=(List<Integer>)s.get("team");
                        boolean fallbackApprove=((Number)s.get("attempt")).intValue()==5 || HUMAN_RANDOM.nextDouble() <(team.contains(1)?0.79:0.63);
                        boolean agree=modelSeatOne?seatOne.vote(s):fallbackApprove;
                        s=run(engine,s,"VOTE",Map.of("approve",String.valueOf(agree)),g,++seq);continue;
                    }
                    if(phase.equals("QUEST")){
                        boolean fallbackFail=(humanRole.equals("MORGANA")||humanRole.equals("ASSASSIN")) && HUMAN_RANDOM.nextDouble()<0.72;
                        boolean fail=modelSeatOne?seatOne.mission(s):fallbackFail;
                        s=run(engine,s,"MISSION",Map.of("fail",String.valueOf(fail)),g,++seq);continue;
                    }
                    if(phase.equals("ASSASSINATE")){
                        if(Boolean.TRUE.equals(s.get("humanTurn"))){
                            if(modelSeatOne)s=run(engine,s,"SAY",Map.of("text",seatOne.assassinationTalk(s)),g,++seq);
                            else s=run(engine,s,"PASS",Map.of(),g,++seq);
                            continue;
                        }
                        if(((Number)s.get("speakingRemaining")).intValue()>0){
                            s=run(engine,s,"NEXT_SPEAKER",Map.of(),g,++seq);continue;
                        }
                        if(humanRole.equals("ASSASSIN")){
                            String fallbackTarget=chooseAssassination(s);
                            String target=modelSeatOne?seatOne.assassinate(s):fallbackTarget;
                            s=run(engine,s,"ASSASSINATE",Map.of("target",target),g,++seq);continue;
                        }
                    }
                    if(List.of("INTEL","VOTE_REVEAL","QUEST_REVEAL","ASSASSINATE").contains(phase)){
                        s=run(engine,s,"CONTINUE",Map.of(),g,++seq);continue;
                    }
                    throw new IllegalStateException("Unexpected phase: "+phase);
                }
                if(!"FINISHED".equals(s.get("phase")))throw new IllegalStateException("step_limit_exceeded");
                finished++;
                LinkedHashMap<String,Object> summary=new LinkedHashMap<>();
                summary.put("kind","game_end");summary.put("winner",s.get("winner"));summary.put("ending",s.get("ending"));
                summary.put("human_role",humanRole);summary.put("steps",seq);
                summary.put("duration_s",Duration.ofNanos(System.nanoTime()-started).toSeconds());
                summary.put("votes",((List<?>)s.get("voteHistory")).size());summary.put("quests",((List<?>)s.get("quests")).size());
                summary.put("reveal",s.get("reveal"));summary.put("simulated_human",true);
                summary.put("seat_1_mode",modelSeatOne?"model":"script");
                AuditLog.record(summary);
                System.out.printf("GAME %d/%d COMPLETE winner=%s human_role=%s actions=%d%n",g,games,s.get("winner"),humanRole,seq);
            }catch(Exception e){
                AuditLog.record(Map.of("kind","game_crash","phase",String.valueOf(s.get("phase")),"step",seq,"reason",e.getClass().getSimpleName(),"details",String.valueOf(e.getMessage())));
                System.err.printf("GAME %d/%d FAILED: %s %s%n",g,games,e.getClass().getSimpleName(),e.getMessage());
                System.exit(3);
            }
        }
        System.out.println("COMPLETE: "+finished+" "+(modelSeatOne?"six-agent simulated-player (five model IDs)":"scripted-seat-1")+" games. Check audit for actual model success/fallback counts before calling them fully online.");
    }
}
