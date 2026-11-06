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
                check(++steps<250,"Deadlock in game "+n+" phase "+g.phaseForTests());
                Map<String,Object> s=g.state();
                String phase=(String)s.get("phase");
                phases.merge(phase,1,Integer::sum);
                int round=(Integer)s.get("round"),attempt=(Integer)s.get("attempt");
                check(round>=1&&round<=5,"Invalid quest round");
                check(attempt>=1&&attempt<=5,"Invalid vote attempt");
                check(!s.containsKey("reveal"),"Leaked reveal before terminal state");
                switch(phase){
                    case "DISCUSSION" -> {
                        if(r.nextInt(4)==0)act(g,"SAY",Map.of("text","第"+round+"轮，我要看看上一轮的证据。"));
                        if((Integer)s.get("leader")==1){
                            StringJoiner members=new StringJoiner(",");
                            for(int id:pick(r,(Integer)s.get("teamSize")))members.add(String.valueOf(id));
                            act(g,"PROPOSE",Map.of("team",members.toString()));
                        }
                        int remaining=(Integer)s.get("speakingRemaining");
                        if(remaining>0){
                            if(r.nextBoolean())act(g,"NEXT_SPEAKER");
                            else act(g,"SKIP_DISCUSSION");
                        } else act(g,"OPEN_VOTE");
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
                        if("ASSASSIN".equals(self)){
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
