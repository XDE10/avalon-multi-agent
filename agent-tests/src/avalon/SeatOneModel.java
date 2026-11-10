package avalon;

import java.util.*;

/**
 * Model-driven stand-in for seat #1, confined to the EXACT public/human-view state.
 *
 * Seat #1 now runs the same BotAgent as seats #2..#6: identical layered prompts, the same
 * fixed five-tool registry, the same private-note memory and the same fallbacks. The only
 * difference is the input channel: this adapter rebuilds the agent's view from Game.state()
 * (what the human would see) and never touches Game.rolesForTests(), other agents or the
 * hidden role table. The result is a simulated LLM player, NOT the real named person.
 */
final class SeatOneModel {
    private BotAgent agent;
    private final long seed;
    private int observedVotes=0;
    private int observedQuests=0;

    SeatOneModel(){this(System.nanoTime());}
    SeatOneModel(long seed){this.seed=seed;}

    /** Creates the seat-1 agent once the human-view state reveals its own role. */
    void bind(Map<String,Object> state){
        if(agent!=null)return;
        Object role=state.get("selfRole");
        if(!(role instanceof String r))throw new IllegalStateException("seat 1 role not yet dealt");
        ArrayList<Integer> known=new ArrayList<>();
        if(state.get("privateKnowledgeSeats") instanceof List<?> seats)
            for(Object s:seats)if(s instanceof Number n)known.add(n.intValue());
        agent=new BotAgent(1,r,known,seed);
    }
    ModelGateway gateway(){
        if(agent==null)throw new IllegalStateException("seat 1 not bound");
        return agent.modelGateway;
    }
    String model(){return agent!=null?agent.modelGateway.model:
        System.getenv().getOrDefault("AVALON_SEAT_1_MODEL",ModelGateway.defaultModel(1));}

    /** Feeds newly revealed public facts, exactly as Game does for the other agents. */
    @SuppressWarnings("unchecked")
    private List<String> sync(Map<String,Object> state){
        bind(state);
        if(state.get("voteHistory") instanceof List<?> ballots){
            for(;observedVotes<ballots.size();observedVotes++){
                Map<String,Object> b=(Map<String,Object>)ballots.get(observedVotes);
                Map<Integer,Boolean> votes=new LinkedHashMap<>();
                if(b.get("votes") instanceof Map<?,?> raw)
                    for(var e:raw.entrySet())votes.put(((Number)e.getKey()).intValue(),Boolean.TRUE.equals(e.getValue()));
                agent.observeVote(votes,seats(b.get("team")),Boolean.TRUE.equals(b.get("approved")),
                    ((Number)b.get("attempt")).intValue());
            }
        }
        if(state.get("quests") instanceof List<?> quests){
            for(;observedQuests<quests.size();observedQuests++){
                Map<String,Object> q=(Map<String,Object>)quests.get(observedQuests);
                agent.observeQuest(seats(q.get("team")),((Number)q.get("fails")).intValue());
            }
        }
        agent.setPublicEvidence(PublicEvidenceLedger.fromSnapshot(state.get("publicEvidence")));
        ArrayList<String> history=new ArrayList<>();
        if(state.get("timeline") instanceof List<?> rows)for(Object item:rows)if(item instanceof String s)history.add(s);
        return history;
    }
    private static List<Integer> seats(Object raw){
        ArrayList<Integer> out=new ArrayList<>();
        if(raw instanceof List<?> xs)for(Object x:xs)if(x instanceof Number n)out.add(n.intValue());
        return out;
    }
    private static int num(Map<String,Object> state,String key){return ((Number)state.get(key)).intValue();}

    String speak(Map<String,Object> state){
        List<String> history=sync(state);
        return agent.speak(num(state,"round"),num(state,"attempt"),num(state,"leader"),seats(state.get("team")),history);
    }

    /** Reply-round turn, when seat 1 was called out after its own speech. */
    String reply(Map<String,Object> state){
        List<String> history=sync(state);
        return agent.speakReply(num(state,"round"),num(state,"attempt"),num(state,"leader"),seats(state.get("team")),
            history,String.valueOf(state.getOrDefault("replyTrigger","")));
    }

    /** Public evil discussion before the assassination (seat 1 is Morgana or the assassin). */
    String assassinationTalk(Map<String,Object> state){
        List<String> history=sync(state);
        ArrayList<Integer> candidates=new ArrayList<>(List.of(1,2,3,4,5,6));
        for(int evil:seats(state.get("evilSeats")))candidates.remove(Integer.valueOf(evil));
        return agent.assassinationTalk(candidates,history);
    }

    String propose(Map<String,Object> state){
        List<String> history=sync(state);
        List<Integer> team=agent.propose(num(state,"teamSize"),num(state,"round"),num(state,"attempt"),
            List.of(1,2,3,4,5,6),history);
        return String.join(",",team.stream().map(String::valueOf).toList());
    }

    /** Post-discussion leader review, identical to the review AI leaders perform. */
    BotAgent.ReviewResult review(Map<String,Object> state){
        List<String> history=sync(state);
        return agent.reviewProposal(num(state,"teamSize"),num(state,"round"),num(state,"attempt"),
            seats(state.get("team")),history);
    }

    boolean vote(Map<String,Object> state){
        List<String> history=sync(state);
        return agent.vote(seats(state.get("team")),num(state,"round"),num(state,"attempt"),num(state,"leader"),history);
    }

    boolean mission(Map<String,Object> state){
        List<String> history=sync(state);
        return agent.sabotage(num(state,"round"),seats(state.get("team")),history);
    }

    String assassinate(Map<String,Object> state){
        List<String> history=sync(state);
        ArrayList<Integer> candidates=new ArrayList<>(List.of(2,3,4,5,6));
        for(int ally:seats(state.get("knownAllySeats")))candidates.remove(Integer.valueOf(ally));
        return String.valueOf(agent.assassinate(candidates,history));
    }
}
