package avalon;
import java.util.*;
import java.util.regex.*;
/** Conservative public-fact and speech/vote consistency checks; never overrides a vote. */
final class SpeechFactVerifier {
    private static final Pattern ROUND=Pattern.compile("第\\s*([1-5一二三四五])\\s*轮");
    private static final Pattern MEMBER=Pattern.compile("(?:#([1-6])|(?:张仁祥|赵康|赵晨兴|秦鉴|乔孟龙|朱泰宇))\\s*(?:也|确实|曾|已经)?\\s*(?:参加|参与|出征|上车|执行)(?:了|过)?(?:这次|该次|任务)?");
    private static final String[] NAMES={"","张仁祥","赵康","赵晨兴","秦鉴","乔孟龙","朱泰宇"};
    static int statedVote(String speech){
        if(speech==null||speech.isBlank())return 0;
        String t=speech.replaceAll("\\s+","");
        boolean no=t.contains("反对这队")||t.contains("投反对")||t.contains("票反对")||t.contains("不赞成")||t.contains("不支持")||t.contains("否决这队")||t.contains("我反对")||t.contains("不会赞成");
        boolean yes=t.contains("我赞成")||t.contains("投赞成")||t.contains("票赞成")||t.contains("我支持")||t.contains("支持这队")||t.contains("同意这队");
        return no&&yes?0:no?-1:yes?1:0;
    }
    static List<String> contradictions(String speech,PublicEvidenceLedger ledger){
        if(speech==null||speech.isBlank())return List.of();
        ArrayList<String> warnings=new ArrayList<>();
        Matcher r=ROUND.matcher(speech);
        while(r.find()){
            String idx=r.group(1);
            int round="一二三四五".contains(idx)&&idx.length()==1?"一二三四五".indexOf(idx)+1:Integer.parseInt(idx);
            List<Integer> actual=ledger.questTeam(round);if(actual.isEmpty())continue;
            int start=r.end(),end=speech.length();
            Matcher next=ROUND.matcher(speech);if(next.find(start))end=next.start();
            String context=speech.substring(start,end);
            Matcher m=MEMBER.matcher(context);
            while(m.find()){
                int sid=m.group(1)!=null?Integer.parseInt(m.group(1)):seatForName(m.group());
                if(sid<1||actual.contains(sid))continue;
                String following=context.substring(m.end(),Math.min(context.length(),m.end()+10));
                if(following.contains("？")||following.contains("?")||following.contains("吗"))continue;
                String before=context.substring(Math.max(0,m.start()-7),m.start());
                if(before.matches("(?s).*(?:没有|未|并非|不是|不曾|别说|假如|如果|误称|谎称|声称)$"))continue;
                warnings.add("第"+round+"轮真实任务成员="+actual+"，不包括 #"+sid);
            }
        }
        return List.copyOf(warnings);
    }
    private static int seatForName(String s){for(int i=1;i<=6;i++)if(s.startsWith(NAMES[i]))return i;return -1;}
}
