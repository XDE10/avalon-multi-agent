package avalon;

import java.util.*;
import java.util.regex.*;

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
        String compact="公开记录过长，采用无推测的确定性摘录；旧记录的逐字内容未全部进入此次请求，不能据此断言其不存在。\n"+
            "较早重要公开事实（可能与最近记录重叠）：\n"+String.join("\n",keptCritical)+
            "\n最近公开记录（逐字、时间顺序）：\n"+recent+
            "（摘录统计：总事件数="+events.size()+"，最近完整事件="+covered+"）";
        // The header is known to fit the reserved allowance; protect the latest event if a huge identifier sneaks in.
        return compact.length()<=maxChars?compact:compact.substring(compact.length()-maxChars);
    }
}

/**
 * R12 Speech Completeness & Quality Guard:
 * 1. Strips thinking blocks, markdown fences, and self-identification prefixes.
 * 2. Truncates overlong model output at complete sentence boundaries (<=160 chars) instead of mid-sentence or fallback.
 * 3. Repairs dangling commas/colons and unclosed quotes; rejects truncated half-sentences and debug/JSON leaks.
 * 4. Detects repetitive/duplicate speech across turns so agents produce fresh, interactive arguments.
 */
final class SpeechGuard {
    private static final Pattern THINK_BLOCK = Pattern.compile("(?is)<think>.*?</think>");
    private static final Pattern CODE_FENCE = Pattern.compile("(?is)```.*?```");
    private static final Pattern SPEAKER_PREFIX = Pattern.compile(
        "^(?:\\s*(?:【?#[1-6]\\s*[^：:】]{0,8}】?|#[1-6]|张仁祥|赵康|赵晨兴|秦鉴|乔孟龙|朱泰宇|发言|回复|我的发言|公开表态)\\s*[：:]\\s*)+");
    private static final Pattern DEBUG_LEAK = Pattern.compile(
        "\\{\\s*\\d+\\s*=|\\[[1-6],\\s*[1-6]\\]|\\btrue\\b|\\bfalse\\b|\"approve\"\\s*:|\"team\"\\s*:|\"fail\"\\s*:|\"target\"\\s*:");
    private static final Pattern DANGLING_SUFFIX = Pattern.compile(
        ".*(?:[，,、；;：:]\\s*)?(?:因为|所以|但是|但|如果|而且|不过|虽然|由于|关于|对于|比如|例如|就是说|也就是说|我认为|我觉得|我想|我建议|是不是|为什么)\\s*[。！？…]?$");
    private static final String SENTENCE_ENDS = "。！？!?…；;";
    private static final String CLAUSE_BREAKS = "，,、：:";

    /** Hard cap for one public utterance (chat bubble). Applies to AI and human alike. */
    static final int SPEECH_MAX = 70;
    /** Upper bound we ask models for; the extra room absorbs punctuation repairs. */
    static final int SPEECH_TARGET = 60;
    /** Review reason shown in the timeline. */
    static final int REASON_MAX = 40;
    private static final Pattern FORMAL = Pattern.compile("首先|其次|再次|最后，|综上|总而言之|基于以上|从逻辑上|值得注意的是|由此可见|一方面|另一方面");

    private SpeechGuard() {}

    /** Cleaned model text (after stripping <think>, code fences, and speaker prefixes) is longer than a bubble allows. */
    static boolean tooLong(String raw) {
        if (raw == null) return false;
        String stripped = stripFormatting(raw).replaceAll("\\s+", "");
        return stripped.length() > SPEECH_MAX;
    }
    /** Reads like a written report rather than table talk. */
    static boolean tooFormal(String s) {
        if (s == null) return false;
        Matcher m = FORMAL.matcher(s);
        int hits = 0;
        while (m.find()) hits++;
        return hits >= 2;
    }
    /** Cuts to the bubble cap at a sentence boundary (used only when every retry was too long). */
    static String fitBubble(int seat, String raw) {
        String text = sanitize(seat, raw);
        if (text.length() <= SPEECH_MAX) return text;
        String cut = truncateAtBoundary(text, SPEECH_MAX);
        return cut.length() > SPEECH_MAX ? cut.substring(0, SPEECH_MAX - 1) + "。" : cut;
    }

    static String stripFormatting(String raw) {
        if (raw == null) return "";
        String text = THINK_BLOCK.matcher(raw).replaceAll(" ").strip();
        int openThink = text.toLowerCase(Locale.ROOT).indexOf("<think>");
        if (openThink >= 0) {
            text = text.substring(0, openThink).strip();
        }
        text = CODE_FENCE.matcher(text).replaceAll(" ").strip();
        text = text.replace("**", "").replace("`", "");
        text = text.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ").strip();
        text = SPEAKER_PREFIX.matcher(text).replaceFirst("").strip();

        if ((text.startsWith("\"") && text.endsWith("\"") && text.length() > 2) ||
            (text.startsWith("“") && text.endsWith("”") && text.length() > 2) ||
            (text.startsWith("「") && text.endsWith("」") && text.length() > 2)) {
            text = text.substring(1, text.length() - 1).strip();
        }
        text = SPEAKER_PREFIX.matcher(text).replaceFirst("").strip();
        return text;
    }

    static String sanitize(int seat, String raw) {
        String text = stripFormatting(raw);
        if (text.isEmpty()) return "";

        if (text.startsWith("{") && text.endsWith("}")) return "";

        text = text.replaceAll("(?i)\\btrue\\b", "赞成").replaceAll("(?i)\\bfalse\\b", "反对");
        text = text.replaceAll("\\[([1-6]),\\s*([1-6])\\]", "#$1、#$2");

        if (text.length() > SPEECH_MAX) {
            text = truncateAtBoundary(text, SPEECH_MAX);
        }

        if (text.length() >= 22 && DANGLING_SUFFIX.matcher(text).matches()) {
            int lastBreak = lastIndexOfAny(text, SENTENCE_ENDS + CLAUSE_BREAKS, text.length() - 2);
            if (lastBreak >= 12) {
                text = text.substring(0, lastBreak + 1).strip();
            }
        }

        while (!text.isEmpty() && CLAUSE_BREAKS.indexOf(text.charAt(text.length() - 1)) >= 0) {
            text = text.substring(0, text.length() - 1).strip();
        }
        if (text.isEmpty()) return "";

        char last = text.charAt(text.length() - 1);
        if ("。！？!?…~”’」』）)".indexOf(last) < 0) {
            text = text + "。";
        }

        text = balancePair(text, '“', '”');
        text = balancePair(text, '『', '』');
        text = balancePair(text, '「', '」');
        text = balancePair(text, '（', '）');

        if (text.length() > SPEECH_MAX) {
            text = truncateAtBoundary(text, SPEECH_MAX - 1);
            if (!text.isEmpty() && "。！？!?…".indexOf(text.charAt(text.length() - 1)) < 0) {
                text = text.substring(0, Math.min(SPEECH_MAX - 1, text.length())) + "。";
            }
            text = balancePair(text, '“', '”');
            text = balancePair(text, '『', '』');
            text = balancePair(text, '「', '」');
            text = balancePair(text, '（', '）');
        }
        return text;
    }

    static boolean isCompleteAndValid(String s) {
        if (s == null || s.length() < 4 || s.length() > SPEECH_MAX) return false;
        if (DEBUG_LEAK.matcher(s).find()) return false;
        if (s.contains("作为AI") || s.contains("作为语言模型") || s.contains("系统提示")) return false;
        if (s.length() < 12 && DANGLING_SUFFIX.matcher(s).matches()) return false;
        return true;
    }

    static boolean isRepetitive(String candidate, List<String> ownHistory, List<String> publicHistory) {
        if (candidate == null || candidate.isBlank()) return true;
        String norm = normalizeForCompare(candidate);
        if (norm.length() < 6) return true;

        if (ownHistory != null) {
            int start = Math.max(0, ownHistory.size() - 6);
            for (int i = ownHistory.size() - 1; i >= start; i--) {
                String prev = normalizeForCompare(ownHistory.get(i));
                if (norm.equals(prev) || bigramSimilarity(norm, prev) >= 0.80) return true;
            }
        }
        if (publicHistory != null) {
            int checked = 0;
            for (int i = publicHistory.size() - 1; i >= 0 && checked < 6; i--) {
                String line = publicHistory.get(i);
                if (!line.startsWith("#")) continue;
                checked++;
                int colon = line.indexOf('：');
                String body = colon >= 0 ? line.substring(colon + 1) : line;
                String prev = normalizeForCompare(body);
                if (norm.equals(prev) || bigramSimilarity(norm, prev) >= 0.84) return true;
            }
        }
        return false;
    }

    private static String normalizeForCompare(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\s\\p{Punct}，。！？、；：“”‘’（）《》【】『』「」…—]+", "");
    }

    private static double bigramSimilarity(String a, String b) {
        if (a.equals(b)) return 1.0;
        if (a.length() < 4 || b.length() < 4) return 0.0;
        Set<String> sa = new HashSet<>();
        Set<String> sb = new HashSet<>();
        for (int i = 0; i < a.length() - 1; i++) sa.add(a.substring(i, i + 2));
        for (int i = 0; i < b.length() - 1; i++) sb.add(b.substring(i, i + 2));
        int inter = 0;
        for (String bg : sa) if (sb.contains(bg)) inter++;
        int union = sa.size() + sb.size() - inter;
        return union == 0 ? 0.0 : (double) inter / union;
    }

    private static String truncateAtBoundary(String text, int maxLen) {
        if (text.length() <= maxLen) return text;
        int bestSentence = lastIndexOfAny(text, SENTENCE_ENDS, maxLen - 1);
        if (bestSentence >= Math.min(24, maxLen / 3)) {
            return text.substring(0, bestSentence + 1).strip();
        }
        int bestClause = lastIndexOfAny(text, CLAUSE_BREAKS, maxLen - 2);
        if (bestClause >= Math.min(24, maxLen / 3)) {
            return text.substring(0, bestClause).strip() + "。";
        }
        return text.substring(0, maxLen - 1).strip() + "。";
    }

    private static int lastIndexOfAny(String text, String chars, int fromIndex) {
        for (int i = Math.min(fromIndex, text.length() - 1); i >= 0; i--) {
            if (chars.indexOf(text.charAt(i)) >= 0) return i;
        }
        return -1;
    }

    private static String balancePair(String text, char open, char close) {
        int opens = 0, closes = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == open) opens++;
            else if (c == close) closes++;
        }
        if (opens > closes && text.length() < SPEECH_MAX) {
            return text + close;
        }
        return text;
    }
}
