package avalon;
import java.util.*;

/** Empirical diagnostics, not a win-rate guarantee. All role inspection is test-only. */
public final class R7MetricsAudit {
  static void act(Game game,String what,Map<String,String> p){
    Map<String,Object> result=game.act(what,p);
    if(!Boolean.TRUE.equals(result.get("ok")))throw new AssertionError(what+": "+result.get("error"));
  }
  static void act(Game game,String what){act(game,what,Map.of());}
  static int seat(Map<Integer,String> roles,String role){return roles.entrySet().stream().filter(e->e.getValue().equals(role)).findFirst().orElseThrow().getKey();}
  public static void main(String[] argv){
    int games=argv.length==0?5000:Integer.parseInt(argv[0]);
    Random random=new Random(20261106L);
    long aiLed=0,aiLedEmpty=0,aiLeaderVotes=0,aiLeaderRejects=0,coEvilQuests=0,doubleBlack=0,aiAssassinAttempts=0,aiAssassinHits=0;
    Map<Integer,Integer> assassinTargets=new TreeMap<>();
    for(int i=0;i<games;i++){
      Game g=new Game();act(g,"START");act(g,"DRAW",Map.of("slot","0"));act(g,"CONTINUE");
      Map<Integer,String> roles=g.rolesForTests();
      int morgana=seat(roles,"MORGANA"),assassin=seat(roles,"ASSASSIN");
      int steps=0;
      while(!g.phaseForTests().equals("FINISHED")){
        if(++steps>300)throw new AssertionError("Deadlock");
        Map<String,Object> s=g.state();String phase=(String)s.get("phase");
        switch(phase){
          case "DISCUSSION" -> {
            int leader=(int)s.get("leader"),size=(int)s.get("teamSize");
            if(leader!=1){aiLed++;if(((List<?>)s.get("team")).isEmpty())aiLedEmpty++;}
            else {
              List<Integer> options=new ArrayList<>(List.of(1,2,3,4,5,6));
              Collections.shuffle(options,random);options=options.subList(0,size);
              StringJoiner joiner=new StringJoiner(",");for(int id:options)joiner.add(String.valueOf(id));
              act(g,"PROPOSE",Map.of("team",joiner.toString()));
            }
            while((int)g.state().get("speakingRemaining")>0)act(g,"NEXT_SPEAKER");
            act(g,"OPEN_VOTE");
          }
          case "VOTE" -> act(g,"VOTE",Map.of("approve",String.valueOf(random.nextDouble()<0.55)));
          case "VOTE_REVEAL" -> {
            int leader=(int)s.get("leader");
            if(leader!=1){
              aiLeaderVotes++;
              Map<?,?> votes=(Map<?,?>)s.get("votes");
              if(Boolean.FALSE.equals(votes.get(leader)))aiLeaderRejects++;
            }
            act(g,"CONTINUE");
          }
          case "QUEST" -> act(g,"MISSION",Map.of("fail",String.valueOf(Game.evil(roles.get(1))&&random.nextDouble()<0.6)));
          case "QUEST_REVEAL" -> {
            List<?> team=(List<?>)s.get("team");
            if(team.contains(morgana)&&team.contains(assassin)){
              coEvilQuests++;if((int)s.get("questFails")>=2)doubleBlack++;
            }
            act(g,"CONTINUE");
          }
          case "ASSASSINATE" -> {
            if(assassin!=1){
              aiAssassinAttempts++;
              act(g,"CONTINUE");
              String ending=(String)g.state().get("ending");
              if("EVIL".equals(g.state().get("winner")))aiAssassinHits++;
              java.util.regex.Matcher matcher=java.util.regex.Pattern.compile("#(\\d+) ").matcher(ending);
              if(matcher.find())assassinTargets.merge(Integer.parseInt(matcher.group(1)),1,Integer::sum);
            }else{
              ArrayList<Integer> targets=new ArrayList<>(List.of(2,3,4,5,6));targets.remove(Integer.valueOf(morgana));
              act(g,"ASSASSINATE",Map.of("target",String.valueOf(targets.get(random.nextInt(targets.size())))));
            }
          }
          default -> throw new AssertionError("Unexpected "+phase);
        }
      }
    }
    System.out.printf(Locale.ROOT,"R7 metrics %d games | AI leader empty proposals %d/%d | leader rejects own team %d/%d (%.2f%%) | double-black among two-evil quests %d/%d (%.2f%%) | AI assassin hits %d/%d (%.2f%%) | target seats %s%n",
      games,aiLedEmpty,aiLed,aiLeaderRejects,aiLeaderVotes,100.0*aiLeaderRejects/Math.max(1,aiLeaderVotes),doubleBlack,coEvilQuests,100.0*doubleBlack/Math.max(1,coEvilQuests),aiAssassinHits,aiAssassinAttempts,100.0*aiAssassinHits/Math.max(1,aiAssassinAttempts),assassinTargets);
  }
}
