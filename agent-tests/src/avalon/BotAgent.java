package avalon;

import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.function.Predicate;

/** An independent decision-maker: no role table and no other bots' private observations. */
final class BotAgent {
    final int seat;
    final RoommateProfiles.Profile profile;
    final Random random;
    final String role;
    final List<Integer> knowledge;
    final ArrayList<String> personalHistory = new ArrayList<>();
    final AgentBeliefState beliefs;
    final Map<Integer,Integer> suspicion;
    private volatile String authoritativeEvidence="";
    private volatile PublicEvidenceLedger publicLedger;
    final ArrayList<String> evidenceNotes=new ArrayList<>();
    record VoteObservation(Map<Integer,Boolean> votes,List<Integer> team,int attempt){}
    final ArrayList<VoteObservation> voteEvidence=new ArrayList<>();
    record QuestObservation(List<Integer> team,int fails){}
    final ArrayList<QuestObservation> questEvidence=new ArrayList<>();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    final HttpClient http = HTTP;
    final ModelGateway modelGateway;

    private String lastRoundSpeech = "";
    private int lastSpeechRound = 0;
    private int lastSpeechAttempt = 0;
    /** Agent-authored private notes (from the optional private_note tool argument). Never public. */
    final ArrayList<String> privateNotes = new ArrayList<>();
    private static final int NOTES_IN_PROMPT = 4;
    /** Leader review outcome: final team plus the one-line public reason the model gave. */
    record ReviewResult(List<Integer> team, String reason) {}

    BotAgent(int seat, String role, List<Integer> knowledge, long seed) {
        this(seat,role,knowledge,seed,new ModelGateway(seat));
    }

    BotAgent(int seat, String role, List<Integer> knowledge, long seed, ModelGateway modelGateway) {
        this.seat=seat; this.profile=RoommateProfiles.get(seat); this.role=role; this.knowledge=List.copyOf(knowledge); this.random=new Random(seed);
        this.modelGateway=modelGateway;
        this.beliefs=new AgentBeliefState(seat,role,knowledge,profile.evidenceRigor());
        this.suspicion=beliefs.mutableScores();
    }
    void setPublicEvidence(PublicEvidenceLedger ledger){publicLedger=ledger;authoritativeEvidence=ledger==null?"":ledger.render();}
    boolean evil() {return role.equals("ASSASSIN") || role.equals("MORGANA");}
    boolean knowsEvil(int sid){return "MERLIN".equals(role)&&knowledge.contains(sid);}
    String persona(){
        return profile.prompt(role);
    }
    String roleKnowledgeDescription(){
        return switch(role){
            case "MERLIN" -> "你秘密知道"+knowledge+"是两名邪恶阵营玩家，但不知道他们各自是刺客还是莫甘娜。";
            case "PERCIVAL" -> "你看到"+knowledge+"两名梅林候选，其中一位是真梅林，另一位是伪装的莫甘娜；你无法分辨。";
            case "MORGANA" -> "你知道"+knowledge+"中的那位是你的邪恶同伴刺客；你可以伪装梅林欺骗派西维尔。";
            case "ASSASSIN" -> "你知道"+knowledge+"中的那位是你的邪恶同伴莫甘娜；终局须猜测梅林，而不是提前知道梅林身份。";
            default -> "你是普通忠臣，没有任何可靠的开局身份情报；别把他人的自称当作事实。";
        };
    }
    /**
     * Layers 2 and 3 of the system prompt. Layer 2 (seat + persona) is byte-identical for this
     * seat in every game; layer 3 (secret role) is identical for every request in one game.
     * Nothing phase- or turn-specific belongs here: speech and every action share this text,
     * and all live state goes to the end of the user message.
     */
    String systemInfo() {
        return "【你的座位与人格】你扮演 #"+seat+"（"+Game.name(seat)+"）。"+profile.corePrompt()+
            "\n【本局秘密身份】你本局的身份是"+Game.roleName(role)+"（"+(evil()?"邪恶":"正义")+"阵营）。"+
            roleKnowledgeDescription()+"除此之外，你不知道其他人的真实身份。"+
            "\n"+RoleGuides.prompt(role)+
            "\n"+profile.rolePrompt(role);
    }

    private int goodWins(){int n=0;for(QuestObservation q:questEvidence)if(q.fails()==0)n++;return n;}
    private int evilWins(){return questEvidence.size()-goodWins();}

    /** Objective current state only. No Java-computed trust or suspicion: the model judges. */
    private String situation(int quest,int attempt,int leader,List<Integer> team){
        int teamSize=Game.TEAM_SIZES[Math.max(0,Math.min(4,quest-1))];
        StringBuilder sb=new StringBuilder("【当前局势】");
        if(quest<=0)sb.append("终局刺杀阶段。");
        else if(attempt<=0)sb.append("第").append(quest).append("轮任务执行阶段。");
        else sb.append("第").append(quest).append("轮第").append(attempt).append("次提名，本轮出征 ").append(teamSize).append(" 人。");
        sb.append("任务比分：成功 ").append(goodWins()).append(" / 失败 ").append(evilWins()).append("。");
        if(leader>0)sb.append("队长 #").append(leader).append(" ").append(Game.name(leader))
            .append(leader==seat?"（就是你）":"").append("。");
        if(team!=null && !team.isEmpty())sb.append(attempt<=0?"出征名单：":"当前名单：").append(Game.teamText(team))
            .append(team.contains(seat)?"（你在队伍中）":"（你不在队伍中）").append("。");
        if(attempt==5)sb.append("注意：这是本轮第 5 次提名，若再被否决，邪恶阵营立即获胜。");
        return sb.append("\n").toString();
    }

    private String recentOwnStatements(){
        List<String> recent=personalHistory.size()>6
            ?personalHistory.subList(personalHistory.size()-6,personalHistory.size()):personalHistory;
        return recent.isEmpty()?"（你还没有公开发言）":String.join("\n",recent);
    }
    private String recentNotes(){
        List<String> recent=privateNotes.size()>NOTES_IN_PROMPT
            ?privateNotes.subList(privateNotes.size()-NOTES_IN_PROMPT,privateNotes.size()):privateNotes;
        return recent.isEmpty()?"（暂无）":String.join("\n",recent);
    }
    private void rememberNote(String label,Map<?,?> args){
        String note=GameToolCalling.note(args);
        if(note.isBlank())return;
        privateNotes.add(label+"："+note);
        while(privateNotes.size()>40)privateNotes.remove(0);
    }

    /**
     * User message, most stable first: the append-only public transcript (L4), a marker, then
     * everything that changes per request (L5). Facts appear once: the Java ledger is the only
     * structured summary; the transcript holds the verbatim events.
     */
    private String userPrompt(List<String> publicLog,String situation,String pointers,String task){
        StringBuilder b=new StringBuilder();
        b.append(PublicMemory.render(publicLog)).append("\n").append(AvalonRules.TRANSCRIPT_END).append("\n");
        if(!authoritativeEvidence.isBlank())b.append(authoritativeEvidence).append("\n");
        b.append(situation);
        if(pointers!=null && !pointers.isBlank())b.append(pointers);
        b.append("【你此前的公开发言（不要原样复读）】\n").append(recentOwnStatements()).append("\n");
        b.append("【你写给自己的私人笔记（仅你可见）】\n").append(recentNotes()).append("\n");
        b.append(merlinCoverCheck());
        b.append("【本次任务】").append(task);
        return b.toString();
    }
    private static final java.util.regex.Pattern ACCUSE=java.util.regex.Pattern.compile(
        "怀疑|可疑|不信|不放心|有问题|不对劲|坏人|是坏|踩|换掉|换下|最像");
    /**
     * Merlin only: how readable this seat's own public record is to the assassin, measured with
     * Merlin's lawful private knowledge. Plain counts, no instructions about other players.
     * Lives in L5 (end of the user message), so it never disturbs the cached prefix.
     */
    String merlinCoverCheck(){
        if(!"MERLIN".equals(role))return "";
        int votes=0,accurate=0;
        for(VoteObservation v:voteEvidence){
            Boolean mine=v.votes().get(seat);
            if(mine==null)continue;
            votes++;
            boolean dirty=v.team().stream().anyMatch(this::knowsEvil);
            if(mine!=dirty)accurate++;
        }
        int speeches=0,pointed=0;
        for(String line:personalHistory){
            speeches++;
            boolean hit=false;
            for(String clause:line.split("(?<=[。！？!?；;，,])")){
                if(!ACCUSE.matcher(clause).find())continue;
                for(int bad:knowledge)if(clause.contains("#"+bad)||clause.contains(Game.name(bad)))hit=true;
            }
            if(hit)pointed++;
        }
        if(votes==0 && speeches==0)return "";
        StringBuilder sb=new StringBuilder("【梅林自查（仅你可见）】");
        sb.append("你的公开投票里，有 ").append(accurate).append("/").append(votes)
          .append(" 次和真实阵营完全吻合（反对有坏人的车、赞成干净的车）；你的发言里，有 ")
          .append(pointed).append("/").append(speeches).append(" 次把矛头指向了真正的坏人。刺客终局会翻看这些记录。");
        boolean readable=(votes>=2 && accurate*4>=votes*3) || (speeches>=2 && pointed*2>=speeches);
        if(readable)sb.append("你现在太“准”了，很像梅林。如果这次不是决定胜负的关键时刻，考虑来一次代价小的“失误”来掩护自己。");
        return sb.append("\n").toString();
    }
    void observeQuest(List<Integer> team,int fails){
        // Public evidence only. This does not reveal which person submitted a fail card.
        beliefs.quest(questEvidence.size()+1,team,fails);
        questEvidence.add(new QuestObservation(List.copyOf(team),fails));
        evidenceNotes.add("任务队伍"+Game.teamText(team)+(fails==0?"成功":"出现"+fails+"张失败卡")+"；不能据此断定具体由谁提交失败卡");
    }
    void observeVote(Map<Integer,Boolean> publicVotes,List<Integer> team,boolean approved,int attempt){
        voteEvidence.add(new VoteObservation(Map.copyOf(publicVotes),List.copyOf(team),attempt));
        beliefs.publicVotes(questEvidence.size()+1,attempt,publicVotes,team,approved);
        ArrayList<String> yes=new ArrayList<>(),no=new ArrayList<>();
        for(var entry:publicVotes.entrySet())(entry.getValue()?yes:no).add(Game.name(entry.getKey()));
        evidenceNotes.add("第"+attempt+"次提名："+Game.teamText(team)+"；赞成："+String.join("、",yes)+"；反对："+String.join("、",no)+"；"+(approved?"通过":"否决"));
    }
    private void auditFallback(String action,String reason){
        // A cancelled Future is audited by Game at the batch boundary, not a second time here.
        if(Thread.currentThread().isInterrupted())return;
        AuditLog.record(Map.of("kind","agent_fallback","seat",seat,"model",modelGateway.model,"action",action,"reason",reason));
    }
    private void auditInvalidDecision(String action,String reason){
        AuditLog.record(Map.of("kind","model_validation_failure","seat",seat,
            "model",modelGateway.model,"action",action,"reason",reason));
    }
    private void remember(String statement){
        if(personalHistory.size()>300)personalHistory.remove(0);
        personalHistory.add(statement);
    }

    /**
     * Pointers into the transcript (who spoke last, who addressed this seat). The lines
     * themselves are already in the public record; this only directs attention.
     */
    private String discussionPointers(List<String> publicHistory) {
        if (publicHistory == null || publicHistory.isEmpty()) return "";
        String directedAtMe = "";
        String lastSpeakerLine = "";
        String myTag = "#" + seat;
        String myName = Game.name(seat);
        for (int i = publicHistory.size() - 1; i >= 0; i--) {
            String line = publicHistory.get(i);
            if (line.startsWith("第") && line.contains("次提名。队长是")) break;
            if (line.startsWith("#") && !line.startsWith(myTag + " ")) {
                if (lastSpeakerLine.isEmpty()) lastSpeakerLine = line;
                if (directedAtMe.isEmpty() && (line.contains(myTag) || line.contains(myName))) directedAtMe = line;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (!lastSpeakerLine.isEmpty()) sb.append("【上一位发言者】").append(lastSpeakerLine).append("\n");
        if (!directedAtMe.isEmpty() && !directedAtMe.equals(lastSpeakerLine))
            sb.append("【本轮点名你的发言】").append(directedAtMe).append("\n");
        return sb.toString();
    }

    private int inferSpeechStance(String speech) {
        if (speech == null || speech.isBlank()) return 0;
        boolean pos = speech.contains("赞成") || speech.contains("支持") || speech.contains("同意")
            || speech.contains("可以试") || speech.contains("愿意给") || speech.contains("通过") || speech.contains("这队可");
        boolean neg = speech.contains("反对") || speech.contains("不同意") || speech.contains("否决")
            || speech.contains("不能过") || speech.contains("不放心") || speech.contains("信不过") || speech.contains("换人");
        if (pos && !neg) return 1;
        if (neg && !pos) return -1;
        return 0;
    }

    String localFallback(int leader,List<Integer> proposed){
        return localFallback(leader,proposed,List.of());
    }
    String localFallback(int leader,List<Integer> proposed,List<String> publicHistory){
        // When no model is connected, distinct people still act and speak differently.
        // Never copy private identity knowledge into public speech.
        String latest="";
        for(int i=publicHistory.size()-1;i>=0;i--){
            String line=publicHistory.get(i);
            if(line.startsWith("#")&&!line.startsWith("#"+seat+" ")){latest=line;break;}
        }
        String[] candidates=profile.fallbackLines().toArray(String[]::new);
        String line=candidates[(personalHistory.size()+random.nextInt(candidates.length))%candidates.length];
        if(personalHistory.size()>0 && line.equals(personalHistory.get(personalHistory.size()-1))){
            line=candidates[(personalHistory.size()+2)%candidates.length];
        }
        if(!latest.isBlank() && random.nextDouble()<0.48){
            String excerpt=latest;
            int pos=excerpt.indexOf('：');if(pos>=0)excerpt=excerpt.substring(pos+1);
            excerpt=excerpt.length()>24?excerpt.substring(0,24)+"……":excerpt;
            line="关于刚才『"+excerpt+"』，"+line;
        }else if(!evidenceNotes.isEmpty()&&random.nextDouble()<profile.evidenceRigor()*0.55){
            String note=evidenceNotes.get(evidenceNotes.size()-1);
            if(note.length()>38)note=note.substring(0,38)+"……";
            line="我还记得"+note+"。"+line;
        }
        line=SpeechGuard.sanitize(seat,line);
        remember(line);
        return line;
    }

    String speak(int quest,int leader,List<Integer> proposed,List<String> publicHistory){
        return speak(quest,1,leader,proposed,publicHistory);
    }

    String speak(int quest,int attempt,int leader,List<Integer> proposed,List<String> publicHistory){
        String task = proposed.isEmpty()
            ? "队长 #" + leader + " 还没公布名单。轮到你说话了：你希望这轮带谁、不带谁？"
            : leader == seat
            ? "你是队长，名单 " + Game.teamText(proposed) + " 是你定的。大家说完了，轮到你收尾：说说为啥这么选，回一下针对你的质疑。"
            : "轮到你发言了。名单是 " + Game.teamText(proposed) + "。表个态（赞成还是反对、想换谁），给一个理由；可以回应前面某个人，也可以跳身份、保人、踩人。";
        return publicSpeech("speak",task,quest,attempt,leader,proposed,publicHistory,discussionPointers(publicHistory));
    }

    /** Reply round: this seat was called out after its own turn and may answer once. */
    String speakReply(int quest,int attempt,int leader,List<Integer> proposed,List<String> publicHistory,String trigger){
        String task="回应环节：你在自己发言之后被点名了"+(trigger==null||trigger.isBlank()?"":"——"+trigger)
            +"。把针对你的问题回应清楚，解释、反驳、反问，或者顺势甩锅都行。";
        return publicSpeech("reply",task,quest,attempt,leader,proposed,publicHistory,"");
    }

    /** Public evil discussion right before the assassination; both evil roles are revealed. */
    String assassinationTalk(List<Integer> candidates,List<String> publicHistory){
        String task=RoleGuides.assassinationTalk(role)+" 可选的刺杀对象："+Game.teamText(candidates)+"。";
        if(!modelGateway.enabled())return heuristicMerlinGuess(candidates,publicHistory);
        String line=publicSpeech("assassination_talk",task,0,0,-1,List.of(),publicHistory,"");
        return line;
    }
    private String heuristicMerlinGuess(List<Integer> candidates,List<String> publicHistory){
        Map<Integer,Double> evidence=computeMerlinEvidence(candidates,publicHistory);
        int best=candidates.get(0);
        for(int id:candidates)if(evidence.getOrDefault(id,0.0)>evidence.getOrDefault(best,0.0))best=id;
        String line="我觉得#"+best+"最像梅林，他躲坏人躲得太准了。";
        remember(line);
        return line;
    }

    /**
     * One public utterance with bubble-size enforcement. Over-long or report-like replies
     * are retried once or twice; if the model never fits, its best answer is cut at a
     * sentence boundary instead of falling back to a canned line.
     */
    private String publicSpeech(String action,String task,int quest,int attempt,int leader,List<Integer> team,
                                List<String> publicHistory,String pointers){
        AuditLog.beginAction();
        if(!modelGateway.enabled())return localFallback(leader,team,publicHistory);
        try{
            String fullTask=task+" "+AvalonRules.PUBLIC_SPEECH_GUIDANCE+" 只输出你要说的话。";
            String system=systemInfo();
            String context=userPrompt(publicHistory,situation(quest,attempt,leader,team),pointers,fullTask);
            double temp=Math.min(0.9,0.62+profile.volatility()*0.22+profile.initiative()*0.06);
            boolean official=modelGateway.officialEndpoint();
            String[] overLong={null};
            String value=modelGateway.completeValid(system,context,temp,640,candidate->{
                boolean overLimit=SpeechGuard.tooLong(candidate);
                String cleaned=overLimit?SpeechGuard.fitBubble(seat,candidate):SpeechGuard.sanitize(seat,candidate);
                if(!SpeechGuard.isCompleteAndValid(cleaned))return false;
                if(SpeechGuard.tooFormal(cleaned))return false;
                if(!evil() && publicLedger!=null && !SpeechFactVerifier.contradictions(cleaned,publicLedger).isEmpty())return false;
                if(official && SpeechGuard.isRepetitive(cleaned,personalHistory,publicHistory))return false;
                if(overLimit){
                    overLong[0]=cleaned;
                    return false;
                }
                return true;
            },"刚才的发言不合适（太长、太书面、和之前重复，或者跟裁判公布的事实对不上）。"
                +AvalonRules.PUBLIC_SPEECH_GUIDANCE+" 像朋友聊天那样说，不要列点或重复别人的整段发言。");
            String answer=value==null?overLong[0]:SpeechGuard.sanitize(seat,value);
            if(answer==null){auditFallback(action,"no_valid_model_response");return localFallback(leader,team,publicHistory);}
            if(!SpeechGuard.isCompleteAndValid(answer)){auditFallback(action,"response_length_invalid");return localFallback(leader,team,publicHistory);}
            if(value==null)AuditLog.record(Map.of("kind","speech_fitted_to_bubble","seat",seat,"model",modelGateway.model,"action",action));
            remember(answer);
            if("speak".equals(action)||"reply".equals(action)){
                lastRoundSpeech=answer;lastSpeechRound=quest;lastSpeechAttempt=attempt;
            }
            return answer;
        }catch(Exception ignored){auditFallback(action,"invalid_model_output");return localFallback(leader,team,publicHistory);}
    }

    /** The LLM may propose legal actions, but Java remains the sole authority. */
    private Map<?,?> decision(String action,String noteLabel,String situation,String instruction,List<String> publicLog,Predicate<Map<?,?>> validator,String retryHint){
        AuditLog.beginAction();
        if(!modelGateway.enabled())return Map.of();
        String toolName=GameToolCalling.nameForAction(action);
        try{
            String system=systemInfo();
            String user=userPrompt(publicLog,situation,"",instruction+"\n"+GameToolCalling.actionDirective(toolName));
            String value=modelGateway.completeToolValid(system,user,0.20,320,candidate->{
                Map<?,?> parsed=Json.extractObject(candidate);
                return parsed!=null && GameToolCalling.validArguments(toolName,parsed)
                    && (validator==null || validator.test(parsed));
            },retryHint,toolName);
            if(value==null){auditInvalidDecision(action,"no_valid_native_tool_call:"+modelGateway.lastOutcome);return Map.of();}
            Map<?,?> map=Json.extractObject(value);
            if(map!=null){rememberNote(noteLabel,map);return map;}
            auditInvalidDecision(action,"invalid_native_tool_arguments:"+modelGateway.lastOutcome);return Map.of();
        }catch(Exception e){
            auditInvalidDecision(action,"native_tool_exception:"+e.getClass().getSimpleName());
            return Map.of();
        }
    }

    private List<Integer> heuristicPropose(int size,List<Integer> pool){
        // Every Agent plans from its own lawful knowledge and own observed public evidence.
        ArrayList<Integer> candidates=new ArrayList<>(pool);
        Collections.shuffle(candidates,random);
        HashMap<Integer,Double> estimates=new HashMap<>();
        for(int candidate:candidates){
            double observed=suspicion.getOrDefault(candidate,0);
            double analytical=profile.evidenceRigor();
            double noise=(random.nextDouble()-0.5)*(1-analytical)*5.0;
            estimates.put(candidate,observed+noise);
        }
        candidates.sort(Comparator.comparingDouble(estimates::get));
        LinkedHashSet<Integer> picks=new LinkedHashSet<>();
        if(random.nextDouble()<0.49+profile.initiative()*0.45)picks.add(seat);
        // Not all Evil leaders always propose their partner: too easy for the human to detect.
        if(evil() && random.nextDouble()<("MORGANA".equals(role)?0.22:0.33)+profile.risk()*0.43){
            for(int ally:knowledge)if(ally!=seat && pool.contains(ally)&&picks.size()<size)picks.add(ally);
        }
        for(int sid:candidates){
            if(picks.size()>=size)break;
            if(knowsEvil(sid) && random.nextDouble()>0.02+profile.risk()*0.13)continue;
            picks.add(sid);
        }
        for(int sid:candidates)if(picks.size()<size)picks.add(sid);
        return new ArrayList<>(picks).subList(0,size);
    }

    private static List<Integer> validateProposedTeam(Map<?,?> map, int size, List<Integer> pool) {
        List<Integer> rawList = Json.extractSeatList(map, "team");
        if (rawList == null || rawList.size() != size) return null;
        LinkedHashSet<Integer> members = new LinkedHashSet<>();
        for (Integer id : rawList) {
            if (id == null || !pool.contains(id) || !members.add(id)) return null;
        }
        return new ArrayList<>(members);
    }

    List<Integer> propose(int size,int quest,List<Integer> pool,List<String> publicHistory){
        return propose(size,quest,1,pool,publicHistory);
    }
    List<Integer> propose(int size,int quest,int attempt,List<Integer> pool,List<String> publicHistory){
        String prompt="你是本轮队长，现在先公布初步名单：从席位 "+pool+" 中提名恰好 "+size+" 位玩家。"+
            "根据你自己对全部公开记录的判断，选出最符合你阵营利益的队伍。名单公布后大家会讨论，你在投票前还有一次复核机会。";
        Map<?,?> answer=decision("propose","第"+quest+"轮第"+attempt+"次·提名",situation(quest,attempt,seat,List.of()),
            prompt,publicHistory,
            m -> validateProposedTeam(m,size,pool)!=null,
            "队伍必须恰好包含 "+size+" 个来自 "+pool+" 的不同席位。");
        List<Integer> validated = validateProposedTeam(answer, size, pool);
        if (validated != null) return validated;
        if(modelGateway.enabled())auditFallback("propose","invalid_or_absent_team");
        return heuristicPropose(size,pool);
    }

    /** Exactly one post-discussion leader review, before the secret ballot. */
    ReviewResult reviewProposal(int size,int quest,int attempt,List<Integer> original,List<String> discussion){
        String prompt="【队长复核】你在讨论开始时公布的名单是 "+Game.teamText(original)+"，现在全体发言已经结束。"+
            "请重新评估这支队伍：如果讨论里出现了让你改变判断的理由（例如有人给出了你之前没注意到的票型或任务矛盾），就修改名单；"+
            "如果你仍然认为原名单最好，就维持。两种选择都正常，关键是理由要来自公开记录。"+
            "最终名单必须从 1 至 6 中选择恰好 "+size+" 位互不重复的玩家。"+
            "reason 参数写一句会公开展示给所有玩家的理由（"+SpeechGuard.REASON_MAX+" 字以内，口语化），说明你为什么维持或修改。";
        Map<?,?> answer=decision("review_proposal","第"+quest+"轮第"+attempt+"次·复核",situation(quest,attempt,seat,original),
            prompt,discussion,
            m->validateProposedTeam(m,size,List.of(1,2,3,4,5,6))!=null,
            "最终队伍必须恰好包含 "+size+" 位不同玩家；请用一句简短理由说明最终决定。");
        List<Integer> checked=validateProposedTeam(answer,size,List.of(1,2,3,4,5,6));
        if(checked==null){
            if(modelGateway.enabled())auditFallback("review_proposal","missing_or_illegal_review");
            return new ReviewResult(List.copyOf(original),"");
        }
        String reason=answer.get("reason") instanceof String r?SpeechGuard.sanitize(seat,r):"";
        if(reason.length()>SpeechGuard.REASON_MAX)reason=SpeechGuard.fitBubble(seat,reason.substring(0,SpeechGuard.REASON_MAX));
        if(!SpeechGuard.isCompleteAndValid(reason))reason="";
        return new ReviewResult(checked,reason);
    }

    boolean heuristicVote(List<Integer> team,int quest,int attempt){return heuristicVote(team,quest,attempt,-1);}
    boolean heuristicVote(List<Integer> team,int quest,int attempt,int leader){
        // Leaders overwhelmingly support their announced proposals.
        if(leader==seat)return random.nextDouble()<0.975;
        // The fifth failed vote loses the game for Good. Evil may exploit that.
        if(attempt==5)return random.nextDouble()<(evil()?0.18:0.96);
        if("MERLIN".equals(role) && team.stream().anyMatch(this::knowsEvil)){
            boolean publicRisk=team.stream().anyMatch(id->suspicion.getOrDefault(id,0)>=4);
            double p=publicRisk?0.27:0.39;
            p+=0.12*(profile.risk()-0.5);
            if(team.contains(seat))p+=0.12;
            if(attempt>=4)p+=0.13;
            return random.nextDouble()<Math.max(0.19,Math.min(0.70,p));
        }
        int suspicious=0;
        for(int sid:team)if(suspicion.getOrDefault(sid,0)>=4)suspicious++;
        double p=team.contains(seat)?0.76:0.46;
        p+=0.22*(profile.risk()-0.5)+0.13*(profile.agreeableness()-0.5);
        p+=0.09*(profile.initiative()-0.5);
        if(evil()){
            boolean partner=knowledge.stream().anyMatch(team::contains);
            p=partner?0.77+0.13*profile.risk():0.35+0.15*profile.risk();
            if("MORGANA".equals(role))p+=0.055*(profile.agreeableness()-0.3);
        }else if(suspicious>0){
            p-=Math.min(0.48,suspicious*(0.08+0.16*profile.evidenceRigor()));
        }
        if("PERCIVAL".equals(role)){
            long candidates=team.stream().filter(knowledge::contains).count();
            if(candidates==1)p+=0.035;
        }
        // Maintain consistency with own speech in the same round if fallback is invoked
        if(lastSpeechRound==quest && lastSpeechAttempt==attempt){
            int stance=inferSpeechStance(lastRoundSpeech);
            if(stance>0)p=Math.max(p,0.82);
            else if(stance<0)p=Math.min(p,0.18);
        }
        return random.nextDouble()<Math.max(0.05,Math.min(0.95,p));
    }
    boolean vote(List<Integer> team,int quest,int attempt,List<String> publicHistory){return vote(team,quest,attempt,-1,publicHistory);}
    boolean vote(List<Integer> team,int quest,int attempt,int leader,List<String> publicHistory){
        StringBuilder consistencyHint = new StringBuilder();
        if (leader == seat) {
            consistencyHint.append("这支队伍是你自己作为队长确定的；除非你改变了判断，通常应当赞成。");
        } else if (lastSpeechRound == quest && lastSpeechAttempt == attempt && !lastRoundSpeech.isBlank()) {
            consistencyHint.append("你本轮公开说过：『").append(lastRoundSpeech)
                .append("』。票型投完会公开，如果和你说的不一样，想好到时候怎么解释。");
        }
        String prompt = consistencyHint +
            "现在对名单 "+Game.teamText(team)+" 进行秘密投票：赞成或反对。票型会在所有人投完后公开。";
        Map<?,?> answer=decision("vote","第"+quest+"轮第"+attempt+"次·投票",situation(quest,attempt,leader,team),
            prompt,publicHistory,
            m -> Json.extractBoolean(m,"approve","赞成","反对")!=null,
            "请明确选择赞成或反对，不要弃权。");
        Boolean b = Json.extractBoolean(answer,"approve","赞成","反对");
        if (b != null) return b;
        if(modelGateway.enabled())auditFallback("vote","invalid_or_absent_approve");
        return heuristicVote(team,quest,attempt,leader);
    }
    boolean heuristicSabotage(int quest){return heuristicSabotage(quest,List.of());}
    boolean heuristicSabotage(int quest,List<Integer> team){
        if(!evil())return false;
        double chance=(quest==1?0.38:0.69)+profile.risk()*0.24+profile.initiative()*0.06;
        chance += "MORGANA".equals(role)?-0.07:0.04;
        boolean allyOnTeam=knowledge.stream().anyMatch(team::contains);
        if(allyOnTeam){chance="MORGANA".equals(role)?0.18+profile.risk()*0.11:0.62+profile.risk()*0.18;}
        return random.nextDouble()<Math.min(0.96,chance);
    }
    boolean sabotage(int quest,List<String> publicHistory){return sabotage(quest,List.of(),publicHistory);}
    boolean sabotage(int quest,List<Integer> team,List<String> publicHistory){
        if(!evil())return false;
        boolean allyOnTeam=knowledge.stream().anyMatch(team::contains);
        int evilFailsSoFar=evilWins(), goodSuccessSoFar=goodWins();
        String tacticalNote = (evilFailsSoFar == 2)
            ? "邪恶阵营已经破坏了两次任务，本次只要出现一张失败卡就直接获胜。"
            : (goodSuccessSoFar == 2 ? "正义阵营已经完成两次任务，若本次任务再成功，就只剩刺杀梅林这一次翻盘机会。" : "");
        String prompt = "你是邪恶阵营的任务成员，本次出征名单 "+Game.teamText(team)+"。"+
            tacticalNote +
            (allyOnTeam?"你的邪恶同伴也在队中；你们看不到对方的选择，两张失败卡会更明显地暴露你们。":"")+
            "请权衡破坏任务与隐藏身份，秘密选择提交成功卡或失败卡。";
        Map<?,?> answer=decision("sabotage","第"+quest+"轮·任务",situation(quest,0,-1,team),
            prompt,publicHistory,
            m -> Json.extractBoolean(m,"fail","失败","成功")!=null,
            "请在成功卡与失败卡之间作出一个明确选择。");
        Boolean b = Json.extractBoolean(answer,"fail","失败","成功");
        if (b != null) return b;
        if(modelGateway.enabled())auditFallback("sabotage","invalid_or_absent_fail");
        return heuristicSabotage(quest,team);
    }

    private Map<Integer,Double> computeMerlinEvidence(List<Integer> goodCandidates, List<String> publicHistory) {
        HashMap<Integer,Double> evidence=new HashMap<>();
        for(int sid:goodCandidates)evidence.put(sid,0.0);
        for(VoteObservation vote:voteEvidence){
            boolean evilPresent=vote.team().stream().anyMatch(knowledge::contains)
                || vote.team().contains(seat);
            for(int candidate:goodCandidates){
                boolean supported=Boolean.TRUE.equals(vote.votes().get(candidate));
                double weight=evilPresent?(supported?-0.7:0.95):(supported?0.38:-0.4);
                evidence.merge(candidate,weight,Double::sum);
            }
        }
        for(QuestObservation quest:questEvidence){
            if(quest.fails()==0 && quest.team().stream().noneMatch(knowledge::contains) && !quest.team().contains(seat))
                for(int candidate:goodCandidates)if(quest.team().contains(candidate))evidence.merge(candidate,0.12,Double::sum);
        }
        for(String speech:publicHistory){
            for(int candidate:goodCandidates){
                if(!speech.startsWith("#"+candidate+" "))continue;
                for(int bad:knowledge){
                    if((speech.contains("#"+bad+" ")||speech.contains(Game.name(bad))) &&
                        (speech.contains("怀疑")||speech.contains("不信任")||speech.contains("反对")))
                        evidence.merge(candidate,0.30,Double::sum);
                }
            }
        }
        return evidence;
    }

    int assassinate(List<Integer> goodCandidates,List<String> publicHistory){
        String prompt = "你是刺客，正义已经完成三次任务。你只能在这些合法席位 "+goodCandidates+" 中选择一人刺杀梅林；你不知道真正的梅林是谁。"+
            "回顾全部公开记录：谁的投票总能避开邪恶玩家、谁的判断准得反常、谁在刻意隐藏自己的判断、派西维尔可能在保护谁。"+
            "选出你认为最可能是梅林的人，提交刺杀目标。";
        Map<?,?> answer=decision("assassinate","终局·刺杀",situation(0,0,-1,List.of()),
            prompt,publicHistory,
            m -> {
                Integer t = Json.extractSeatInt(m.get("target"));
                return t != null && goodCandidates.contains(t);
            },
            "刺杀目标必须从合法席位 "+goodCandidates+" 中选择一人。");
        Integer target = Json.extractSeatInt(answer.get("target"));
        if(target != null && goodCandidates.contains(target))return target;
        if(modelGateway.enabled())auditFallback("assassinate","invalid_or_absent_target");
        Map<Integer,Double> evidence = computeMerlinEvidence(goodCandidates, publicHistory);
        int best=goodCandidates.get(0);double high=Double.NEGATIVE_INFINITY;
        for(int sid:goodCandidates){
            double score=evidence.getOrDefault(sid,0.0)+random.nextDouble()*2.2;
            if(score>high){high=score;best=sid;}
        }
        return best;
    }
}
