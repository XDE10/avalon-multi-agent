package avalon;

import java.util.*;

public final class EngineTests {
    private static int assertions=0;
    private static void check(boolean condition,String reason) {
        assertions++;
        if(!condition) throw new AssertionError(reason);
    }
    private static Map<String,String> arg(String... pairs) {
        Map<String,String> m=new LinkedHashMap<>();
        for(int i=0;i<pairs.length;i+=2)m.put(pairs[i],pairs[i+1]);
        return m;
    }
    private static void action(Game g,String type,Map<String,String> args){
        Map<String,Object> r=g.act(type,args);
        check(Boolean.TRUE.equals(r.get("ok")),"Action "+type+" failed: "+r.get("error"));
    }
    private static void rejected(Game g,String type,Map<String,String> args){
        String before=Json.stringify(g.state());
        Map<String,Object> result=g.act(type,args);
        check(Boolean.FALSE.equals(result.get("ok")),"Should reject: "+type+" "+args);
        check(before.equals(Json.stringify(g.state())),"Rejection changed state: "+type);
    }
    private static String role(Game g,int seat){return g.rolesForTests().get(seat);}
    private static int seatForRole(Game g,String r){
        for(var e:g.rolesForTests().entrySet())if(e.getValue().equals(r))return e.getKey();
        throw new AssertionError("Missing role "+r);
    }
    private static void initialChecks(Game g){
        check("LOBBY".equals(g.state().get("phase")),"Fresh lobby");
        rejected(g,"DRAW",arg("slot","0"));
        rejected(g,"VOTE",arg("approve","true"));
        action(g,"START",Map.of());
        check("DRAW".equals(g.state().get("phase")),"Start->draw");
        check(!g.state().containsKey("selfRole"),"Pre-draw secret leaked");
        rejected(g,"DRAW",arg("slot","9"));
        rejected(g,"DRAW",arg("slot","-1"));
        action(g,"DRAW",arg("slot","3"));
        check("INTEL".equals(g.state().get("phase")),"Draw->intel");
        check(g.rolesForTests().size()==6,"Six roles");
        check(new HashSet<>(g.rolesForTests().values()).size()==6,"Unique roles");
        check(g.state().get("selfRole").equals(role(g,1)),"My role matches");
        check(!Json.stringify(g.state().get("players")).contains("MERLIN"),"Player roster secret");
        String intel=(String)g.state().get("privateIntel");
        switch(role(g,1)) {
            case "MERLIN" -> {
                check(intel.contains(Game.name(seatForRole(g,"MORGANA"))),"Merlin sees Morgana");
                check(intel.contains(Game.name(seatForRole(g,"ASSASSIN"))),"Merlin sees assassin");
            }
            case "PERCIVAL" -> {
                check(intel.contains(Game.name(seatForRole(g,"MERLIN"))),"Percival sees Merlin candidate");
                check(intel.contains(Game.name(seatForRole(g,"MORGANA"))),"Percival sees Morgana candidate");
            }
            case "ASSASSIN" -> check(intel.contains(Game.name(seatForRole(g,"MORGANA"))),"Assassin sees ally");
            case "MORGANA" -> check(intel.contains(Game.name(seatForRole(g,"ASSASSIN"))),"Morgana sees ally");
            default -> check(!intel.contains("#"),"Servant cannot see players");
        }
        rejected(g,"DRAW",arg("slot","0"));
        rejected(g,"MISSION",arg("fail","true"));
        rejected(g,"SAY",arg("text","hello"));
        action(g,"CONTINUE",Map.of());
        check("DISCUSSION".equals(g.state().get("phase")),"Intel->discussion, no night");
        if((Integer)g.state().get("leader")==1) rejected(g,"OPEN_VOTE",Map.of());
        rejected(g,"PROPOSE",arg("team","1,1"));
    }
    private static int finishGame(Game g){
        int steps=0;
        while(!"FINISHED".equals(g.state().get("phase"))) {
            if(++steps>260)throw new AssertionError("Deadlocked at "+Json.stringify(g.state()));
            String phase=(String)g.state().get("phase");
            switch(phase) {
                case "DISCUSSION" -> {
                    int leader=(Integer)g.state().get("leader");
                    int size=(Integer)g.state().get("teamSize");
                    if(leader==1){
                        List<String> chosen=new ArrayList<>();
                        for(int i=1;i<=size;i++)chosen.add(String.valueOf(i));
                        rejected(g,"PROPOSE",arg("team","1,1"));
                        action(g,"PROPOSE",arg("team",String.join(",",chosen)));
                    }
                    rejected(g,"SKIP_DISCUSSION",Map.of());
                    rejected(g,"REPLY",arg("target","2"));
                    finishTalk(g);
                    action(g,"OPEN_VOTE",Map.of());
                }
                case "VOTE" -> {
                    rejected(g,"VOTE",arg("approve","undefined"));
                    action(g,"VOTE",arg("approve","true"));
                }
                case "VOTE_REVEAL" -> action(g,"CONTINUE",Map.of());
                case "QUEST" -> {
                    if(!Game.evil(role(g,1)))rejected(g,"MISSION",arg("fail","true"));
                    action(g,"MISSION",arg("fail","false"));
                }
                case "QUEST_REVEAL" -> action(g,"CONTINUE",Map.of());
                case "ASSASSINATE" -> {
                    check(((List<?>)g.state().get("evilSeats")).size()==2,"Evil revealed for the assassination talk");
                    if(Boolean.TRUE.equals(g.state().get("humanTurn"))){action(g,"SAY",arg("text","我觉得#3最像梅林。"));break;}
                    if((Integer)g.state().get("speakingRemaining")>0){
                        if("ASSASSIN".equals(role(g,1)))rejected(g,"ASSASSINATE",arg("target","2"));
                        action(g,"NEXT_SPEAKER",Map.of());break;
                    }
                    if("ASSASSIN".equals(role(g,1))){
                        int ally=seatForRole(g,"MORGANA");
                        rejected(g,"ASSASSINATE",arg("target","1"));
                        rejected(g,"ASSASSINATE",arg("target",String.valueOf(ally)));
                        int target=2;
                        while(target==ally)target++;
                        action(g,"ASSASSINATE",arg("target",String.valueOf(target)));
                    } else action(g,"CONTINUE",Map.of());
                }
                default -> throw new AssertionError("Unexpected phase "+phase);
            }
        }
        check(Set.of("GOOD","EVIL").contains(g.state().get("winner")),"Winner assigned");
        check(g.state().containsKey("reveal"),"Full reveal at end");
        check(((List<?>)g.state().get("reveal")).size()==6,"Six identities revealed");
        rejected(g,"VOTE",arg("approve","true"));
        return steps;
    }
    /** Plays every turn in order; the human speaks or passes when its turn comes. */
    private static void finishTalk(Game g){
        int guard=0;
        while((Integer)g.state().get("speakingRemaining")>0){
            check(++guard<20,"Discussion did not terminate");
            if(Boolean.TRUE.equals(g.state().get("humanTurn"))){
                if(guard%2==0)action(g,"PASS",Map.of());
                else action(g,"SAY",arg("text","#3 你上轮咋投的赞成？"));
            }else{
                rejected(g,"SAY",arg("text","插话"));
                action(g,"NEXT_SPEAKER",Map.of());
            }
        }
    }
    private static void set(Game g,String field,Object value) {
        try {
            var f=Game.class.getDeclaredField(field);f.setAccessible(true);f.set(g,value);
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void midGameRestart(){
        Game g=new Game();action(g,"START",Map.of());action(g,"DRAW",arg("slot","0"));action(g,"CONTINUE",Map.of());
        action(g,"RESTART",Map.of());
        check("DRAW".equals(g.phaseForTests()),"Restart returns to draw");
        check(g.rolesForTests().isEmpty(),"Restart erased prior roles");
        check(((List<?>)g.state().get("messages")).isEmpty(),"Restart cleared messages");
        check(!g.state().containsKey("selfRole"),"Restart hides previous role");
    }
    private static void forcedFifthRejection(){
        Game g=new Game();
        action(g,"START",Map.of());action(g,"DRAW",arg("slot","0"));action(g,"CONTINUE",Map.of());
        set(g,"phase","VOTE_REVEAL");set(g,"attempt",5);set(g,"approved",false);
        action(g,"CONTINUE",Map.of());
        check("FINISHED".equals(g.phaseForTests()),"Fifth rejected proposal ends game");
        check("EVIL".equals(g.state().get("winner")),"Evil wins fifth rejected proposal");
        check(String.valueOf(g.state().get("ending")).contains("五次"),"Rejection reason");
    }
    /** A trailing empty team field must not be silently discarded by String.split. */
    private static void rejectMalformedTeamCSV(){
        Game g=new Game();action(g,"START",Map.of());action(g,"DRAW",arg("slot","0"));
        action(g,"CONTINUE",Map.of());
        set(g,"leader",1);
        rejected(g,"PROPOSE",arg("team","1,2,"));
        rejected(g,"PROPOSE",arg("team","1,2,,"));
    }
    private static void serverHostValidation(){
        int port=8765;
        for(String host:List.of("127.0.0.1:8765","localhost:8765","LOCALHOST:8765","[::1]:8765")){
            check(Server.isAllowedHost(List.of(host),port),"Expected loopback Host: "+host);
        }
        check(!Server.isAllowedHost(null,port),"Missing Host rejected");
        check(!Server.isAllowedHost(List.of("localhost:8765","attacker.example:8765"),port),"Duplicate Host rejected");
        for(String host:List.of("","attacker.example:8765","localhost","localhost:8766","localhost.:8765","127.0.0.1:08765","[::1]","[::1]:8765:80")){
            check(!Server.isAllowedHost(List.of(host),port),"Unexpected Host accepted: "+host);
        }
        for(String origin:List.of("http://127.0.0.1:8765","http://localhost:8765","http://[::1]:8765")){
            check(Server.isAllowedOrigin(origin,port),"Expected loopback Origin: "+origin);
        }
        check(!Server.isAllowedOrigin("http://attacker.example:8765",port),"Attacker Origin rejected");
    }
    public static void main(String[] args) {
        long start=System.nanoTime();
        serverHostValidation();
        rejectMalformedTeamCSV();
        forcedFifthRejection();
        midGameRestart();
        Map<String,Integer> roleFrequency=new TreeMap<>();
        int count=args.length>0?Integer.parseInt(args[0]):1000,maxSteps=0;
        if(count<1 || count>20000)throw new IllegalArgumentException("Simulation games must be between 1 and 20000");
        for(int i=0;i<count;i++){
            Game g=new Game();
            initialChecks(g);
            roleFrequency.merge(role(g,1),1,Integer::sum);
            maxSteps=Math.max(maxSteps,finishGame(g));
        }
        check(roleFrequency.size()==6,"Cover all six human roles");
        String encoded=Json.stringify(Map.of("test","A\"\\\n\r\t\u0001中"));
        check(encoded.contains("\\u0001"),"Control characters escaped");
        double seconds=(System.nanoTime()-start)/1e9;
        System.out.printf(Locale.ROOT,"PASS: %d simulated complete games, %d assertions, max %d steps, %.2fs%n",count,assertions,maxSteps,seconds);
        System.out.println("Human role coverage: "+roleFrequency);
        System.out.flush(); System.err.flush(); System.exit(0);
    }
}
