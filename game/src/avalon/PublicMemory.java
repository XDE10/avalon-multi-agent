package avalon;

import java.util.*;

/** Public-only transcript packing. Retains every event when inside the configured budget.
 * Deterministic compaction never accesses private roles or private task submissions.
 */
final class PublicMemory {
    private PublicMemory(){}
    static final int DEFAULT_LIMIT=48000;
    static int limit(){
        try{return Math.max(4000,Math.min(150000,Integer.parseInt(System.getenv().getOrDefault("AVALON_CONTEXT_CHARS","48000"))));}
        catch(NumberFormatException e){return DEFAULT_LIMIT;}
    }
    static String render(List<String> events){return render(events,limit());}
    static String render(List<String> events,int maxChars){
        String full=String.join("\n",events);
        if(full.length()<=maxChars)return "公开对局记录（完整，按发生顺序）:\n"+full;
        // Preserve newest speech and all critical public voting/quest facts, without inventing a summary.
        ArrayList<String> critical=new ArrayList<>();
        for(String line:events){
            if(line.matches("^公开票型 #\\d+ .*" )||line.startsWith("投票揭晓：")||
                line.matches("^第\\d+轮任务：.*")||line.startsWith("队长#")||line.startsWith("终局：")) critical.add(line);
        }
        int criticalBudget=maxChars/3;
        ArrayList<String> keptCritical=new ArrayList<>();
        int used=0;
        for(int i=critical.size()-1;i>=0;i--){
            String entry=critical.get(i);
            if(used+entry.length()+1>criticalBudget)break;
            keptCritical.add(entry);used+=entry.length()+1;
        }
        Collections.reverse(keptCritical);
        StringBuilder recent=new StringBuilder();
        int covered=0;
        // Reserve header space, then retain most recent records intact, not the oldest part of a truncated string.
        int recentBudget=Math.max(200,maxChars-used-400);
        for(int i=events.size()-1;i>=0;i--){
            String line=events.get(i)+"\n";
            if(recent.length()+line.length()>recentBudget)break;
            recent.insert(0,line);covered++;
        }
        String compact="公开记录过长，采用无推测的确定性摘录；总事件数="+events.size()+"，最近完整事件="+covered+"。"+
            "旧记录的逐字内容未全部进入此次请求，不能据此断言其不存在。\n"+
            "较早重要公开事实（可能与最近记录重叠）：\n"+String.join("\n",keptCritical)+
            "\n最近公开记录（逐字、时间顺序）：\n"+recent;
        // The header is known to fit the reserved allowance; protect the latest event if a huge identifier sneaks in.
        return compact.length()<=maxChars?compact:compact.substring(compact.length()-maxChars);
    }
}
