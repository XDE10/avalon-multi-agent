package avalon;
import java.util.*;

/** 5,000 additional randomized full games: diverse human decisions and full state invariants. */
public final class StressTests {
    private static long checks=0;
    private static void check(boolean b,String message){checks++;if(!b)throw new AssertionError(message);}
    private static void act(Game g,String type,Map<String,String> p){
        Map<String,Object> x=g.act(type,p);
        check(Boolean.TRUE.equals(x.get("ok")), "Rejected "+type+": "+x.get("error")+" @ "+g.phaseForTests());
    }
    private static void act(Game g,String type){act(g,type,Map.of());}
    private static List<Integer> pick(Random r,int n){
        ArrayList<Integer> ids=new ArrayList<>(List.of(1,2,3,4,5,6));
        Collections.shuffle(ids,r);return ids.subList(0,n);
    }

    /** Independent oracle: derived counts, legal ballots, role secrecy and quest attribution. */
    private static void verifyState(Game g,int game,int step){
        Map<String,Object> s=g.state();
        String at="game="+game+" step="+step+" phase="+s.get("phase");
        int good=((Number)s.get("good")).intValue(),evil=((Number)s.get("evil")).intValue();
        @SuppressWarnings("unchecked") List<Map<String,Object>> quests=(List<Map<String,Object>>)s.get("quests");
        @SuppressWarnings("unchecked") List<Map<String,Object>> ballots=(List<Map<String,Object>>)s.get("voteHistory");
        check(good>=0 && evil>=0 && good+evil==quests.size() && quests.size()<=5,"Quest tally mismatch: "+at);
        int goodDerived=0,evilDerived=0;
        for(Map<String,Object> q:quests){
            int fails=((Number)q.get("fails")).intValue();
            @SuppressWarnings("unchecked") List<Integer> members=(List<Integer>)q.get("team");
            check(members.size()>=2 && members.size()<=4 &&
                new HashSet<>(members).size()==members.size(),"Invalid historical quest team: "+at);
            int evilOnTeam=0;
            for(int member:members)if(Game.evil(g.rolesForTests().get(member)))evilOnTeam++;
            check(fails>=0 && fails<=evilOnTeam,"Impossible quest failures: "+at);
            check(Boolean.valueOf(fails==0).equals(q.get("success")),"Quest success flag mismatch: "+at);
            if(fails==0)goodDerived++;else evilDerived++;
        }
        check(good==goodDerived && evil==evilDerived,"Incorrect quest score: "+at);
        int prevRound=0,prevAttempt=0;
        for(Map<String,Object> b:ballots){
            int r=((Number)b.get("round")).intValue(),a=((Number)b.get("attempt")).intValue();
            check(r>=1 && r<=5 && a>=1 && a<=5 &&
                (r>prevRound || (r==prevRound && a>prevAttempt)),"Ballot order invalid: "+at);
            prevRound=r;prevAttempt=a;
            @SuppressWarnings("unchecked") Map<Integer,Boolean> votes=(Map<Integer,Boolean>)b.get("votes");
            check(votes.keySet().equals(Set.of(1,2,3,4,5,6)),"Ballot missing seats: "+at);
            long yes=votes.values().stream().filter(Boolean.TRUE::equals).count();
            check(Boolean.valueOf(yes>=4).equals(b.get("approved")),"Ballot threshold invalid: "+at);
        }
        check(ballots.size()>=quests.size(),"Quest without approved vote: "+at);
        @SuppressWarnings("unchecked") List<Integer> team=(List<Integer>)s.get("team");
        check(new HashSet<>(team).size()==team.size() && team.stream().allMatch(i->i>=1&&i<=6),
            "Active team invalid: "+at);
        check(team.isEmpty() || team.size()==Game.TEAM_SIZES[((Number)s.get("round")).intValue()-1],
            "Active team size invalid: "+at);
        String phase=String.valueOf(s.get("phase"));
        if(!"FINISHED".equals(phase)){
            check(!s.containsKey("reveal") && "".equals(s.get("winner")),"Premature secret or winner: "+at);
        }else{
            String winner=String.valueOf(s.get("winner")),ending=String.valueOf(s.get("ending"));
            check(Set.of("GOOD","EVIL").contains(winner),"Invalid finished winner: "+at);
            check(s.containsKey("reveal") && ((List<?>)s.get("reveal")).size()==6,"No final role reveal: "+at);
            check(("GOOD".equals(winner) && good>=3) ||
                ("EVIL".equals(winner) && (evil>=3 ||
                    (good>=3 && ending.contains("刺客击中")) || ending.contains("五次"))),
                "Winner contradicts game rules: "+at+" score="+good+"/"+evil+" ending="+ending);
        }
        @SuppressWarnings("unchecked") List<Map<String,Object>> players=(List<Map<String,Object>>)s.get("players");
        for(Map<String,Object> p:players)
            check(!p.containsKey("role") && !p.containsKey("faction"),"Private role leaked in roster: "+at);
        @SuppressWarnings("unchecked") List<Map<String,Object>> events=(List<Map<String,Object>>)s.get("publicEvidence");
        for(Map<String,Object> event:events)
            check(!event.containsKey("selfRole") && !event.containsKey("privateIntel") &&
                !event.containsKey("roleBySeat"),"Private role leaked in public ledger: "+at);
    }
    public static void main(String[] argv){
        int games=argv.length>0?Integer.parseInt(argv[0]):5000;
        Random r=new Random(argv.length>1?Long.parseLong(argv[1]):20261106L);
        long start=System.nanoTime();
        Map<String,Integer> roles=new TreeMap<>(),phases=new TreeMap<>(),winners=new TreeMap<>();
        int maxSteps=0,assassinHuman=0,humanQuest=0,rejections=0,fulfilledRounds=0;
        for(int n=0;n<games;n++){
            Game g=new Game();
            check(!g.state().containsKey("selfRole"),"Identity must remain undisclosed in lobby");
            act(g,"START");
            check("DRAW".equals(g.phaseForTests()),"Start must go to draw");
            check(!g.state().containsKey("selfRole"),"Draw must not reveal identity before pick");
            act(g,"DRAW",Map.of("slot",String.valueOf(r.nextInt(6))));
            String self=g.rolesForTests().get(1);
            roles.merge(self,1,Integer::sum);
            check(!g.state().containsKey("reveal"),"Roles leaked after draw");
            act(g,"CONTINUE");
            int steps=0;
            while(!"FINISHED".equals(g.phaseForTests())){
                verifyState(g,n,steps);
                check(++steps<700,"Deadlock in game "+n+" phase "+g.phaseForTests());
                Map<String,Object> s=g.state();
                String phase=(String)s.get("phase");
                phases.merge(phase,1,Integer::sum);
                int round=(Integer)s.get("round"),attempt=(Integer)s.get("attempt");
                check(round>=1&&round<=5,"Invalid quest round");
                check(attempt>=1&&attempt<=5,"Invalid vote attempt");
                check(!s.containsKey("reveal"),"Leaked reveal before terminal state");
                switch(phase){
                    case "DISCUSSION" -> {
                        if(Boolean.TRUE.equals(s.get("awaitingProposal"))){
                            StringJoiner members=new StringJoiner(",");
                            for(int id:pick(r,(Integer)s.get("teamSize")))members.add(String.valueOf(id));
                            act(g,"PROPOSE",Map.of("team",members.toString()));
                        } else if(Boolean.TRUE.equals(s.get("humanTurn"))){
                            if(r.nextBoolean())act(g,"SAY",Map.of("text","第"+round+"轮，#"+(2+r.nextInt(5))+"你上轮咋投的？"));
                            else act(g,"PASS");
                        } else if((Integer)s.get("speakingRemaining")>0) act(g,"NEXT_SPEAKER");
                        else act(g,"OPEN_VOTE");
                    }
                    case "VOTE" -> {
                        // Less predictable than permanently voting yes, including fifth-attempt pressure.
                        boolean yes=r.nextDouble()< (attempt==5 ? .65 : .52);
                        act(g,"VOTE",Map.of("approve",String.valueOf(yes)));
                    }
                    case "VOTE_REVEAL" -> {
                        if(Boolean.FALSE.equals(s.get("approved")))rejections++;
                        act(g,"CONTINUE");
                    }
                    case "QUEST" -> {
                        humanQuest++;
                        boolean fail=Game.evil(self) && r.nextDouble()<.67;
                        act(g,"MISSION",Map.of("fail",String.valueOf(fail)));
                    }
                    case "QUEST_REVEAL" -> {fulfilledRounds++;act(g,"CONTINUE");}
                    case "ASSASSINATE" -> {
                        if(Boolean.TRUE.equals(s.get("humanTurn"))){
                            if(r.nextBoolean())act(g,"SAY",Map.of("text","我觉得#"+(2+r.nextInt(5))+"像梅林。"));
                            else act(g,"PASS");
                        } else if((Integer)s.get("speakingRemaining")>0) act(g,"NEXT_SPEAKER");
                        else if("ASSASSIN".equals(self)){
                            assassinHuman++;
                            int partner=-1;
                            for(var role:g.rolesForTests().entrySet())if(role.getValue().equals("MORGANA"))partner=role.getKey();
                            ArrayList<Integer> candidates=new ArrayList<>(List.of(2,3,4,5,6));
                            candidates.remove(Integer.valueOf(partner));
                            act(g,"ASSASSINATE",Map.of("target",String.valueOf(candidates.get(r.nextInt(candidates.size())))));
                        } else act(g,"CONTINUE");
                    }
                    default -> throw new AssertionError("Unknown phase: "+phase);
                }
            }
            verifyState(g,n,steps);
            Map<String,Object> done=g.state();
            String faction=(String)done.get("winner");
            check(Set.of("GOOD","EVIL").contains(faction),"Invalid winner");
            winners.merge(faction,1,Integer::sum);
            check(done.containsKey("reveal") && ((List<?>)done.get("reveal")).size()==6,"Final roles missing");
            maxSteps=Math.max(maxSteps,steps);
        }
        check(roles.size()==6,"All six human roles must appear");
        check(winners.size()==2,"Both factions must win in a random sample");
        check(phases.containsKey("ASSASSINATE") && phases.containsKey("QUEST") && phases.containsKey("VOTE_REVEAL"),"Missing major phases");
        System.out.printf(Locale.ROOT,"PASS randomized stress: %d games, %d assertions, maxSteps=%d, %.2fs%n",games,checks,maxSteps,(System.nanoTime()-start)/1e9);
        System.out.println("Human roles="+roles+"; winners="+winners+"; phase visits="+phases);
        System.out.println("Extra coverage: public rejections="+rejections+", quest reveals="+fulfilledRounds+", human quest cards="+humanQuest+", human assassin decisions="+assassinHuman);
        // The stress-test CLI is finished here. Exit explicitly so an HTTP client's
        // non-daemon selector/keep-alive thread cannot hold the test runner open.
        System.out.flush();
        System.exit(0);
    }
}
