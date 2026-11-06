package avalon;
import java.util.*;

/** Reviewer smoke: preferences actually alter choices, not merely flavor text. */
public final class PersonaCalibrationTests {
    private static void check(boolean condition,String label){if(!condition)throw new AssertionError(label);}
    public static void main(String[] args){
        int samples=1600;
        double[] rates=new double[7];
        Random selection=new Random(20261106);
        for(int i=0;i<samples;i++){
            ArrayList<Integer> seats=new ArrayList<>(List.of(1,2,3,4,5,6));
            Collections.shuffle(seats,selection);
            List<Integer> team=seats.subList(0,2+(i%3));
            for(int seat=2;seat<=6;seat++){
                BotAgent agent=new BotAgent(seat,"SERVANT_1",List.of(),((long)i+1)*100003L+seat);
                if(agent.heuristicVote(team,2,1))rates[seat]++;
            }
        }
        double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
        System.out.println("Offline approval rates (same randomized set of candidate teams, equal role = Loyal Servant):");
        for(int seat=2;seat<=6;seat++){
            rates[seat]/=samples;
            System.out.printf(Locale.ROOT,"  #%d %-4s  %.1f%%%n",seat,RoommateProfiles.get(seat).name(),rates[seat]*100);
            min=Math.min(min,rates[seat]);max=Math.max(max,rates[seat]);
            check(rates[seat]>.18&&rates[seat]<.85,"Approval policy must be nontrivial for seat="+seat);
        }
        check(max-min>0.045,"Profiles must change observable decision rates, not just prompts; range="+(max-min));
        // Evil persona identity overlays must also influence whether to sabotage.
        double assassin=0,morgana=0;
        for(int i=0;i<samples;i++){
            long seed=i*20261211L+999;
            if(new BotAgent(5,"ASSASSIN",List.of(2),seed).heuristicSabotage(1))assassin++;
            if(new BotAgent(5,"MORGANA",List.of(2),seed).heuristicSabotage(1))morgana++;
        }
        assassin/=samples;morgana/=samples;
        System.out.printf(Locale.ROOT,"  same-person early sabotage: Assassin %.1f%% vs Morgana %.1f%%%n",assassin*100,morgana*100);
        check(assassin>morgana+0.06,"Same persona must shift tactics when holding a different Evil role");
        System.out.println("PASS PersonaCalibrationTests: observable play preferences differ, no 0%/100% deterministic bots");
    }
}
