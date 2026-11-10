package avalon;

import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

/** Authoritative, single-human + five independent-bot Avalon state machine. */
public final class Game {
    static final int HUMAN=1;
    static final List<String> ROLE_POOL=List.of("MERLIN", "PERCIVAL", "SERVANT_1", "SERVANT_2", "MORGANA", "ASSASSIN");
    static final int[] TEAM_SIZES={2,3,4,3,4};
    static final String[] NAMES={"", "张仁祥", "赵康", "赵晨兴", "秦鉴", "乔孟龙", "朱泰宇"};
    // Expanded bounded executor: 12 daemon threads prevent pool starvation during parallel votes/quests and retries.
    private static final ExecutorService AI_POOL=Executors.newFixedThreadPool(12,r->{
        Thread t=new Thread(r,"avalon-ai-request");t.setDaemon(true);return t;
    });
    private final SecureRandom random=new SecureRandom();
    // During synchronous remote calls the most recently published immutable-by-convention
    // state remains available to /api/state without waiting for the game monitor.
    private volatile Map<String,Object> publishedState;
    public Game(){publishedState=state();}
    public Map<String,Object> publishedState(){return publishedState;}

    private final Map<Integer,String> roleBySeat=new HashMap<>();
    private final Map<Integer,BotAgent> bots=new HashMap<>();
    private final ArrayList<String> timeline=new ArrayList<>();
    private final PublicEvidenceLedger ledger=new PublicEvidenceLedger();
    private int proposalRevisions=0;
    private boolean proposalFinalized=false;
    private final ArrayList<Map<String,Object>> messages=new ArrayList<>();
    private final ArrayList<Map<String,Object>> questResults=new ArrayList<>();
    private String phase="LOBBY";
    private long sessionId=0;
    private List<String> shuffledCards=List.of();
    private List<Integer> team=new ArrayList<>();
    private Map<Integer,Boolean> lastVotes=new LinkedHashMap<>();
    private String winner="", ending="";
    private int leader=1, round=1, attempt=1, success=0, failures=0;
    private boolean approved=false;
    private int lastMissionFails=0;
    private int messageCount=0;
    // Explicit, deterministic speaking order; one request = one new utterance.
    private final ArrayList<Integer> speakingQueue=new ArrayList<>();
    private int speakingIndex=0;
    private int lastSpeaker=0;
    private final ArrayList<Map<String,Object>> voteHistory=new ArrayList<>();
    private final Map<Integer,Integer> replyCounts=new HashMap<>();
    private final Map<Integer,Integer> publicVoteStances=new HashMap<>();
    private final ArrayList<Map<String,Object>> consistencyWarnings=new ArrayList<>();

    static long futureTimeoutMillis(){
        return ModelGateway.decisionBudgetMillis();
    }

    static String name(int seat){return NAMES[seat];}
    static String roleName(String role){return switch(role){
        case "MERLIN" -> "梅林"; case "PERCIVAL" -> "派西维尔";
        case "MORGANA" -> "莫甘娜"; case "ASSASSIN" -> "刺客";
        default -> "亚瑟忠臣";};}
    static boolean evil(String role){return "MORGANA".equals(role)||"ASSASSIN".equals(role);}
    static String cardPath(String role){return switch(role){
        case "MERLIN" -> "role-merlin-card.webp";
        case "PERCIVAL" -> "role-percival-card.webp";
        case "MORGANA" -> "role-morgana-card.webp";
        case "ASSASSIN" -> "role-assassin-card.webp";
        case "SERVANT_2" -> "role-servant-2-card.webp";
        default -> "role-servant-card.webp";};}
    private int seatWithRole(String role){for(var e:roleBySeat.entrySet()) if(e.getValue().equals(role))return e.getKey();return -1;}
    private List<Integer> knowledge(int seat) {
        String role=roleBySeat.get(seat);
        if(role==null)return List.of();
        ArrayList<Integer> known=new ArrayList<>();
        switch(role){
            case "MERLIN" -> {
                known.add(seatWithRole("MORGANA")); known.add(seatWithRole("ASSASSIN"));
                Collections.sort(known);
            }
            case "PERCIVAL" -> {
                known.add(seatWithRole("MERLIN")); known.add(seatWithRole("MORGANA"));
                Collections.sort(known);
            }
            case "ASSASSIN" -> known.add(seatWithRole("MORGANA"));
            case "MORGANA" -> known.add(seatWithRole("ASSASSIN"));
            default -> { }
        }
        return known;
    }
    private String intel(int seat){
        String role=roleBySeat.get(seat);
        if(role==null) return "";
        List<Integer> a=knowledge(seat);
        return switch(role){
            case "MERLIN" -> "你已识别两名邪恶阵营成员："+seatText(a.get(0))+"、"+seatText(a.get(1))+"。你不知道谁是刺客，切勿暴露梅林身份。";
            case "PERCIVAL" -> "梅林候选者是："+seatText(a.get(0))+"、"+seatText(a.get(1))+"。其中一位是莫甘娜假扮的先知，你无法直接区分。";
            case "MORGANA" -> "你的邪恶同伴（刺客）是："+seatText(a.get(0))+"。你需要误导派西维尔。";
            case "ASSASSIN" -> "你的邪恶同伴（莫甘娜）是："+seatText(a.get(0))+"。正义完成三次任务后，你有一次刺杀梅林的机会。";
            default -> "你是正义阵营忠臣，开局不知道其他人的身份。请利用公开投票和任务结果推理。";
        };
    }
    private String seatText(int s){return "#"+s+" "+name(s);}
    static String teamText(List<Integer> seats){
        ArrayList<String> names=new ArrayList<>();for(int id:seats)names.add(seatTextStatic(id));
        return String.join("、",names);
    }
    private static String seatTextStatic(int id){return "#"+id+" "+name(id);}
    private void notice(String s){
        timeline.add(s);
    }
    private void syncEvidence(){for(BotAgent bot:bots.values())bot.setPublicEvidence(ledger);}
    private void say(int sid,String s){
        if(s==null || s.isBlank())return;
        String text=SpeechGuard.sanitize(sid,s);
        if(text.isBlank())text=s.strip();
        if(text.length()>160) text=text.substring(0,160);
        messages.add(Map.of("seat",sid,"name",name(sid),"text",text,"id",++messageCount));
        ledger.claim(round,attempt,sid,text);
        publicVoteStances.put(sid,SpeechFactVerifier.statedVote(text));
        List<String> contradictions=SpeechFactVerifier.contradictions(text,ledger);
        if(!contradictions.isEmpty())AuditLog.record(Map.of("kind","public_fact_conflict","seat",sid,"round",round,"attempt",attempt,"details",contradictions));
        lastSpeaker=sid;
        notice("#"+sid+" "+name(sid)+"："+text);
        syncEvidence();
    }
    private Map<String,Object> ok(){Map<String,Object> snapshot=state();publishedState=snapshot;return Map.of("ok",true,"state",snapshot);}
    private Map<String,Object> err(String message){Map<String,Object> snapshot=state();publishedState=snapshot;return Map.of("ok",false,"error",message,"state",snapshot);}
    private void reset() {
        sessionId++;
        roleBySeat.clear();bots.clear();ledger.clear();proposalRevisions=0;proposalFinalized=false;publicVoteStances.clear();consistencyWarnings.clear();timeline.clear();messages.clear();questResults.clear();voteHistory.clear();replyCounts.clear();speakingQueue.clear();speakingIndex=0;lastSpeaker=0;
        shuffledCards=List.of();lastVotes=new LinkedHashMap<>();team=new ArrayList<>();
        leader=1+random.nextInt(6);round=1;attempt=1;success=failures=0;
        winner=ending="";approved=false;lastMissionFails=0;messageCount=0;
        phase="LOBBY";
    }
    private void enterDiscussion(){
        phase="DISCUSSION";
        team=new ArrayList<>();proposalFinalized=false;
        speakingQueue.clear(); replyCounts.clear(); publicVoteStances.clear(); speakingIndex=0;
        notice("第"+round+"轮 · 第"+attempt+"次提名。队长是"+seatText(leader)+"，须组建"+TEAM_SIZES[round-1]+"人队伍。");
        // An AI leader first reveals an INITIAL proposal so discussion has a real team to debate.
        // The leader can still reply on the last speaking turn; the proposal is not a secret.
        if(leader!=HUMAN){
            syncEvidence();
            team=bots.get(leader).propose(TEAM_SIZES[round-1],round,attempt,List.of(1,2,3,4,5,6),new ArrayList<>(timeline));
            notice("队长"+seatText(leader)+"提出初步队伍："+teamText(team)+"。请围绕名单讨论。");
            ledger.proposal(round,attempt,leader,team,false);
            syncEvidence();
        }
        // Stable clockwise turn order starts with the bot after the leader; humans may interject at any time.
        for(int step=1;step<=6;step++){
            int id=(leader-1+step)%6+1;
            if(id!=HUMAN)speakingQueue.add(id);
        }
    }
    private void finishDiscussion(){
        speakingIndex=speakingQueue.size();
        // Team was announced at the START of discussion; no blind proposal here.
    }
    private void nextSpeech(){
        if(speakingIndex>=speakingQueue.size())return;
        int id=speakingQueue.get(speakingIndex++);
        // This snapshot is taken AFTER the preceding speaker's utterance was recorded.
        say(id,bots.get(id).speak(round,attempt,leader,team,new ArrayList<>(timeline)));
        if(speakingIndex>=speakingQueue.size())finishDiscussion();
    }
    private void finish(String faction,String why){
        winner=faction;ending=why;phase="FINISHED";
        notice("终局："+(winner.equals("GOOD")?"正义":"邪恶")+"获胜。"+why);
        ledger.outcome(winner,why);
    }
    private void revealQuest(boolean humanFail) {
        int failCount=0;
        List<String> publicHistory=new ArrayList<>(timeline);
        // Start the shared monotonic deadline BEFORE scheduling, including executor queue time.
        long deadlineNanos=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(futureTimeoutMillis());
        Map<Integer,CompletableFuture<Boolean>> decisions=new LinkedHashMap<>();
        Map<Integer,String> actionIds=new LinkedHashMap<>();
        for(int sid:team){
            if(sid==HUMAN){
                if(humanFail && evil(roleBySeat.get(HUMAN)))failCount++;
            }else{
                BotAgent bot=bots.get(sid);
                String actionId=AuditLog.newActionId();actionIds.put(sid,actionId);
                decisions.put(sid,CompletableFuture.supplyAsync(()->
                    AuditLog.withinAction(actionId,()->ModelGateway.withinDeadline(deadlineNanos,()->
                        bot.sabotage(round,List.copyOf(team),publicHistory))),AI_POOL));
            }
        }
        for(var decision:decisions.entrySet()){
            BotAgent bot=bots.get(decision.getKey());
            boolean fail;
            long waitMs=Math.max(1L,ModelGateway.remainingMillis(deadlineNanos));
            try {fail=decision.getValue().get(waitMs,TimeUnit.MILLISECONDS);}
            catch(InterruptedException e){
                Thread.currentThread().interrupt();
                decision.getValue().cancel(true);
                AuditLog.record(Map.of("kind","agent_fallback","action_id",actionIds.get(decision.getKey()),"seat",decision.getKey(),"model",bot.modelGateway.model,"action","quest","reason","interrupted"));
                fail=bot.heuristicSabotage(round,List.copyOf(team));
            }
            catch(ExecutionException|TimeoutException e){
                decision.getValue().cancel(true);
                AuditLog.record(Map.of("kind","agent_fallback","action_id",actionIds.get(decision.getKey()),"seat",decision.getKey(),"model",bot.modelGateway.model,"action","quest","reason",e instanceof TimeoutException?"future_timeout":"future_failure"));
                fail=bot.heuristicSabotage(round,List.copyOf(team));
            }
            if(fail)failCount++;
        }
        lastMissionFails=failCount;
        if(failCount==0) success++; else failures++;
        var result=new LinkedHashMap<String,Object>();
        result.put("round",round);result.put("leader",leader);result.put("team",new ArrayList<>(team));
        result.put("fails",failCount);result.put("success",failCount==0);
        questResults.add(result);
        ledger.quest(round,List.copyOf(team),failCount);
        for(BotAgent bot:bots.values()) bot.observeQuest(List.copyOf(team),failCount);
        notice("第"+round+"轮任务："+(failCount==0?"黄金圣杯 · 成功":"黑色圣杯 · 失败（"+failCount+"张失败卡）")+"。");
        syncEvidence();
        phase="QUEST_REVEAL";
    }
    private void openMission(){
        if(team.contains(HUMAN)) phase="QUEST";
        else revealQuest(false);
    }
    private void nextRound(){
        round++;attempt=1;
        leader=leader%6+1;
        enterDiscussion();
    }
    private void afterQuest(){
        if(failures>=3){finish("EVIL","邪恶阵营令三项任务失败。");return;}
        if(success>=3){
            phase="ASSASSINATE";
            notice("正义完成三项任务，但刺客仍有最后一次刺杀梅林的机会。");
            return;
        }
        nextRound();
    }
    private void resolveAssassination(int target){
        if(target==seatWithRole("MERLIN"))finish("EVIL","刺客击中梅林 "+seatText(target)+"。");
        else finish("GOOD","刺客误刺 "+seatText(target)+"；梅林成功隐匿。");
    }
    private List<Integer> parseTeam(String str){
        if(str==null||str.isBlank())throw new IllegalArgumentException("请选择队员");
        LinkedHashSet<Integer> s=new LinkedHashSet<>();
        // Preserve trailing empty fields: "1,2," is malformed, not team [1,2].
        for(String part:str.split(",",-1)){
            int seat;
            try {seat=Integer.parseInt(part.trim());}catch(Exception e){throw new IllegalArgumentException("队员编号无效");}
            if(seat<1||seat>6||!s.add(seat))throw new IllegalArgumentException("队员编号重复或越界");
        }
        if(s.size()!=TEAM_SIZES[round-1])throw new IllegalArgumentException("本轮必须选择"+TEAM_SIZES[round-1]+"名队员");
        return new ArrayList<>(s);
    }
    public synchronized Map<String,Object> act(String type,Map<String,String> p){
        try {
            return switch(type){
                case "START" -> {
                    if(!phase.equals("LOBBY")&&!phase.equals("FINISHED"))yield err("对局进行中，不能重复开始");
                    reset();
                    ArrayList<String> roles=new ArrayList<>(ROLE_POOL);
                    Collections.shuffle(roles,random);shuffledCards=roles;
                    phase="DRAW"; notice("欢迎来到圆桌，请从六张牌中抽取自己的身份。");
                    yield ok();
                }
                case "RESTART" -> {
                    reset();
                    ArrayList<String> roles=new ArrayList<>(ROLE_POOL);
                    Collections.shuffle(roles,random);shuffledCards=roles;
                    phase="DRAW"; notice("新一局开始，请重新抽取身份牌。");
                    yield ok();
                }
                case "DRAW" -> {
                    if(!phase.equals("DRAW"))yield err("现在不能重复抽牌");
                    int slot=parseSeatSlot(p.get("slot"));
                    roleBySeat.put(HUMAN,shuffledCards.get(slot));
                    ArrayList<String> remain=new ArrayList<>(shuffledCards);
                    remain.remove(slot);Collections.shuffle(remain,random);
                    for(int sid=2;sid<=6;sid++)roleBySeat.put(sid,remain.get(sid-2));
                    for(int sid=2;sid<=6;sid++)bots.put(sid,new BotAgent(sid,roleBySeat.get(sid),knowledge(sid),random.nextLong()));
                    syncEvidence();
                    phase="INTEL";notice("身份牌已发放。请查看你的私密情报。");
                    yield ok();
                }
                case "CONTINUE" -> {
                    switch(phase){
                        case "INTEL" -> enterDiscussion();
                        case "VOTE_REVEAL" -> {
                            if(approved)openMission();
                            else if(attempt==5)finish("EVIL","连续五次组队被否决。");
                            else {attempt++;leader=leader%6+1;enterDiscussion();}
                        }
                        case "QUEST_REVEAL" -> afterQuest();
                        case "ASSASSINATE" -> {
                            if(roleBySeat.get(HUMAN).equals("ASSASSIN"))yield err("你是刺客，请选择目标");
                            int assassin=seatWithRole("ASSASSIN");
                            int ally=seatWithRole("MORGANA");
                            ArrayList<Integer> candidates=new ArrayList<>(List.of(1,2,3,4,5,6));
                            candidates.remove(Integer.valueOf(assassin));candidates.remove(Integer.valueOf(ally));
                            resolveAssassination(bots.get(assassin).assassinate(candidates,new ArrayList<>(timeline)));
                        }
                        default -> {yield err("当前阶段不能继续");}
                    }
                    yield ok();
                }
                case "NEXT_SPEAKER" -> {
                    if(!phase.equals("DISCUSSION") || speakingIndex>=speakingQueue.size())yield err("当前没有等待发言的 AI");
                    nextSpeech();
                    yield ok();
                }
                case "REPLY" -> {
                    if(!phase.equals("DISCUSSION"))yield err("只能在讨论阶段点名回应");
                    int target=parsePlayer(p.get("target"));
                    if(target==HUMAN)yield err("请选择 AI 玩家回应");
                    if(replyCounts.getOrDefault(target,0)>=3)yield err("该 AI 本轮已经回应三次，请给其他人发言机会");
                    replyCounts.merge(target,1,Integer::sum);
                    notice("请 #"+target+" "+name(target)+" 回应最新观点。");
                    say(target,bots.get(target).speak(round,attempt,leader,team,new ArrayList<>(timeline)));
                    yield ok();
                }
                case "SKIP_DISCUSSION" -> {
                    if(!phase.equals("DISCUSSION"))yield err("当前不在讨论阶段");
                    notice("主持：本轮自由发言结束，进入提名与投票环节。");
                    finishDiscussion();
                    yield ok();
                }
                case "SAY" -> {
                    if(!phase.equals("DISCUSSION"))yield err("仅讨论阶段可以发言");
                    String msg=p.getOrDefault("text","").strip();
                    if(msg.isBlank()||msg.length()>160)yield err("发言字数必须在 1～160 之间");
                    say(HUMAN,msg);
                    // The human's utterance enters public history immediately. The next bot reads it on their own turn.
                    yield ok();
                }
                case "PROPOSE" -> {
                    if(!phase.equals("DISCUSSION")||leader!=HUMAN)yield err("仅当前真人队长可提名队伍");
                    List<Integer> nextTeam=parseTeam(p.get("team"));
                    boolean revised=!team.isEmpty()&&!team.equals(nextTeam);
                    team=nextTeam;
                    ledger.proposal(round,attempt,HUMAN,team,revised);
                    if(revised)proposalRevisions++;
                    notice("队长"+seatText(HUMAN)+(revised?"修改提名：":"初步提名：")+teamText(team)+"。");
                    syncEvidence();
                    yield ok();
                }
                case "OPEN_VOTE" -> {
                    if(!phase.equals("DISCUSSION")||team.size()!=TEAM_SIZES[round-1])yield err("请先完成组队提名");
                    if(speakingIndex<speakingQueue.size())yield err("请先完成讨论或跳过剩余发言");
                    if(leader!=HUMAN){
                        syncEvidence();
                        List<Integer> original=List.copyOf(team);
                        BotAgent.ReviewResult review=bots.get(leader).reviewProposal(TEAM_SIZES[round-1],round,attempt,original,new ArrayList<>(timeline));
                        // Same members in a different order is not a revision.
                        List<Integer> candidate=new HashSet<>(review.team()).equals(new HashSet<>(original))?original:review.team();
                        String because=review.reason().isBlank()?"":"理由："+review.reason();
                        if(!candidate.equals(original)){
                            team=new ArrayList<>(candidate);
                            proposalRevisions++;
                            ledger.proposal(round,attempt,leader,team,true);
                            notice("队长"+seatText(leader)+"听取讨论后修订队伍："+teamText(team)+"。"+because);
                        }else{
                            ledger.confirmed(round,attempt,leader,team);
                            notice("队长"+seatText(leader)+"听取讨论后决定维持提名。"+because);
                        }
                        AuditLog.record(Map.of("kind","team_review","round",round,"attempt",attempt,"leader",leader,
                            "changed",!candidate.equals(original),"from",original,"to",List.copyOf(team),
                            "reason_given",!review.reason().isBlank()));
                    }else{
                        // A human leader may optionally state a public reason when opening the vote.
                        String reason=SpeechGuard.sanitize(HUMAN,p.getOrDefault("reason",""));
                        ledger.confirmed(round,attempt,leader,team);
                        if(!reason.isBlank() && SpeechGuard.isCompleteAndValid(reason))
                            notice("队长"+seatText(HUMAN)+"确认名单："+teamText(team)+"。理由："+reason);
                    }
                    proposalFinalized=true;
                    syncEvidence();
                    finishDiscussion();
                    phase="VOTE";notice("所有人秘密投票，请选择赞成或反对。");
                    yield ok();
                }
                case "VOTE" -> {
                    if(!phase.equals("VOTE"))yield err("现在不能投票");
                    String val=p.getOrDefault("approve","");
                    if(!val.equals("true")&&!val.equals("false"))yield err("票型无效");
                    lastVotes=new LinkedHashMap<>();lastVotes.put(HUMAN,Boolean.parseBoolean(val));
                    List<String> history=new ArrayList<>(timeline);
                    long deadlineNanos=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(futureTimeoutMillis());
                    Map<Integer,CompletableFuture<Boolean>> results=new LinkedHashMap<>();
                    Map<Integer,String> actionIds=new LinkedHashMap<>();
                    for(int i=2;i<=6;i++){
                        BotAgent bot=bots.get(i);
                        String actionId=AuditLog.newActionId();actionIds.put(i,actionId);
                        results.put(i,CompletableFuture.supplyAsync(()->
                            AuditLog.withinAction(actionId,()->ModelGateway.withinDeadline(deadlineNanos,()->
                                bot.vote(team,round,attempt,leader,history))),AI_POOL));
                    }
                    for(int i=2;i<=6;i++){
                        BotAgent bot=bots.get(i);
                        boolean approve;
                        long waitMs=Math.max(1L,ModelGateway.remainingMillis(deadlineNanos));
                        try {approve=results.get(i).get(waitMs,TimeUnit.MILLISECONDS);}
                        catch(InterruptedException e){
                            Thread.currentThread().interrupt();
                            results.get(i).cancel(true);
                            AuditLog.record(Map.of("kind","agent_fallback","action_id",actionIds.get(i),"seat",i,"model",bot.modelGateway.model,"action","vote","reason","interrupted"));
                            approve=bot.heuristicVote(team,round,attempt,leader);
                        }
                        catch(ExecutionException|TimeoutException e){
                            results.get(i).cancel(true);
                            AuditLog.record(Map.of("kind","agent_fallback","action_id",actionIds.get(i),"seat",i,"model",bot.modelGateway.model,"action","vote","reason",e instanceof TimeoutException?"future_timeout":"future_failure"));
                            approve=bot.heuristicVote(team,round,attempt,leader);
                        }
                        lastVotes.put(i,approve);
                    }
                    long count=lastVotes.values().stream().filter(Boolean::booleanValue).count();
                    approved=count>=4;phase="VOTE_REVEAL";
                    LinkedHashMap<String,Object> ballot=new LinkedHashMap<>();
                    ballot.put("round",round);ballot.put("attempt",attempt);
                    ballot.put("leader",leader);ballot.put("team",new ArrayList<>(team));
                    ballot.put("votes",new LinkedHashMap<>(lastVotes));ballot.put("approved",approved);
                    voteHistory.add(ballot);
                    for(var ballotEntry:lastVotes.entrySet()){
                        int stated=publicVoteStances.getOrDefault(ballotEntry.getKey(),0);
                        if(stated!=0 && (stated>0)!=ballotEntry.getValue()){
                            Map<String,Object> warning=Map.of("round",round,"attempt",attempt,"seat",ballotEntry.getKey(),"stated_vote",stated>0,"actual_vote",ballotEntry.getValue());
                            consistencyWarnings.add(warning);
                            AuditLog.record(Map.of("kind","action_consistency_warning","round",round,"attempt",attempt,"seat",ballotEntry.getKey()));
                        }
                    }
                    ledger.ballot(round,attempt,leader,List.copyOf(team),lastVotes,approved);
                    notice("投票揭晓：赞成 "+count+"，反对 "+(6-count)+"。"+(approved?"队伍通过。":"队伍被否决。"));
                    for(int id=1;id<=6;id++) notice("公开票型 #"+id+" "+name(id)+" "+(lastVotes.get(id)?"赞成":"反对")+"；队伍 "+teamText(team)+"；第"+round+"轮第"+attempt+"次提名。");
                    for(BotAgent bot:bots.values())bot.observeVote(new LinkedHashMap<>(lastVotes),List.copyOf(team),approved,attempt);
                    syncEvidence();
                    yield ok();
                }
                case "MISSION" -> {
                    if(!phase.equals("QUEST")||!team.contains(HUMAN))yield err("你不是本次任务执行者");
                    String fail=p.getOrDefault("fail","");
                    if(!fail.equals("true")&&!fail.equals("false"))yield err("任务卡无效");
                    if(fail.equals("true")&&!evil(roleBySeat.get(HUMAN)))yield err("正义阵营只能提交成功圣杯");
                    revealQuest(Boolean.parseBoolean(fail));
                    yield ok();
                }
                case "ASSASSINATE" -> {
                    if(!phase.equals("ASSASSINATE")||!"ASSASSIN".equals(roleBySeat.get(HUMAN)))yield err("只有当前真人刺客可选择目标");
                    int target=parsePlayer(p.get("target"));
                    if(target==HUMAN || target==seatWithRole("MORGANA"))yield err("不能刺杀自己或同伙");
                    resolveAssassination(target);yield ok();
                }
                default -> err("未知操作");
            };
        }catch(IllegalArgumentException e){return err(e.getMessage());}
    }
    private int parseSeatSlot(String s){
        try {int x=Integer.parseInt(s);if(x>=0&&x<6)return x;}catch(Exception ignored){}
        throw new IllegalArgumentException("请选择有效的身份牌");
    }
    private int parsePlayer(String s){
        try {int x=Integer.parseInt(s);if(x>=1&&x<=6)return x;}catch(Exception ignored){}
        throw new IllegalArgumentException("目标席位无效");
    }
    /** Sanitized state for the local human. No unrevealed bot roles are included. */
    public synchronized Map<String,Object> state(){
        LinkedHashMap<String,Object> s=new LinkedHashMap<>();
        s.put("session",sessionId);s.put("phase",phase);s.put("round",round);s.put("attempt",attempt);s.put("teamSize",TEAM_SIZES[Math.min(4,round-1)]);
        s.put("leader",leader);s.put("team",new ArrayList<>(team));s.put("teamNames",teamText(team));
        s.put("good",success);s.put("evil",failures);s.put("approved",approved);
        s.put("votes",phase.equals("VOTE_REVEAL")?new LinkedHashMap<>(lastVotes):Map.of());
        s.put("questFails",phase.equals("QUEST_REVEAL")?lastMissionFails:null);
        s.put("quests",new ArrayList<>(questResults));s.put("timeline",new ArrayList<>(timeline));
        s.put("voteHistory",new ArrayList<>(voteHistory));
        s.put("publicEvidence",ledger.snapshot());
        s.put("publicFacts",ledger.render());
        s.put("proposalRevisions",proposalRevisions);
        s.put("proposalFinalized",proposalFinalized);
        s.put("actionConsistencyWarnings",new ArrayList<>(consistencyWarnings));
        s.put("speakingRemaining",phase.equals("DISCUSSION")?speakingQueue.size()-speakingIndex:0);
        s.put("nextSpeaker",phase.equals("DISCUSSION")&&speakingIndex<speakingQueue.size()?speakingQueue.get(speakingIndex):0);
        s.put("lastSpeaker",lastSpeaker);
        s.put("messages",new ArrayList<>(messages));
        s.put("winner",winner);s.put("ending",ending);
        s.put("human",HUMAN);
        boolean goMode="opencode_go".equalsIgnoreCase(System.getenv().getOrDefault("AVALON_PROVIDER", "glm"));
        boolean modelEnabled=goMode ? !System.getenv().getOrDefault("OPENCODE_GO_API_KEY", "").isBlank()
                                     : !System.getenv().getOrDefault("GLM_API_KEY", "").isBlank();
        s.put("aiMode", !modelEnabled?"RULE_BOT":goMode?"OPENCODE_GO_CONFIGURED":"GLM_CONFIGURED");
        List<Map<String,Object>> players=new ArrayList<>();
        for(int i=1;i<=6;i++)players.add(i==HUMAN?Map.of("seat",i,"name",name(i),"human",true):Map.of("seat",i,"name",name(i),"human",false,"personaTitle",RoommateProfiles.get(i).title()));
        s.put("players",players);
        if(!phase.equals("LOBBY")&&!phase.equals("DRAW")){
            String role=roleBySeat.get(HUMAN);
            s.put("selfRole",role);
            s.put("selfRoleName",roleName(role));
            s.put("selfFaction",evil(role)?"EVIL":"GOOD");
            s.put("selfCard","/assets/role-cards/"+cardPath(role));
            s.put("privateIntel",intel(HUMAN));
            // Seat numbers already described in privateIntel; lets a model-driven seat #1 reuse BotAgent.
            s.put("privateKnowledgeSeats",knowledge(HUMAN));
        }
        if(phase.equals("ASSASSINATE")||phase.equals("FINISHED"))s.put("assassinSeat",seatWithRole("ASSASSIN"));
        if("ASSASSIN".equals(roleBySeat.get(HUMAN)) && !phase.equals("LOBBY") && !phase.equals("DRAW"))s.put("knownAllySeats",knowledge(HUMAN));
        if(phase.equals("FINISHED")){
            ArrayList<Map<String,Object>> reveal=new ArrayList<>();
            for(int i=1;i<=6;i++)reveal.add(Map.of("seat",i,"name",name(i),"role",roleName(roleBySeat.get(i)),"faction",evil(roleBySeat.get(i))?"EVIL":"GOOD","card","/assets/role-cards/"+cardPath(roleBySeat.get(i))));
            s.put("reveal",reveal);
        }
        return s;
    }
    // Package-private verification hooks; never returned by HTTP.
    Map<Integer,String> rolesForTests(){return Map.copyOf(roleBySeat);}
    String phaseForTests(){return phase;}
}
