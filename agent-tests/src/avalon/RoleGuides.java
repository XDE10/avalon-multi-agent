package avalon;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Per-role playbooks shared by every player holding that role (config/role_guides.json).
 * Unlike RoommateProfiles, this is about the role, not the person. It is inserted into the
 * per-game system layer (L3), so it never changes within a game and stays cache-friendly.
 */
final class RoleGuides {
    private RoleGuides(){}
    private static final List<String> ROLES=List.of("MERLIN","PERCIVAL","SERVANT","MORGANA","ASSASSIN");
    private static final List<String> SECTIONS=List.of("speech","actions","bluffs","pitfalls");
    private static final Map<String,String> SECTION_TITLES=Map.of(
        "speech","发言","actions","组队、投票与任务","bluffs","可以用的套路","pitfalls","常见失误");
    private static final Map<String,String> PROMPTS;
    private static final Map<String,String> ASSASSINATION_TALK;
    static {
        Object[] loaded=load();
        @SuppressWarnings("unchecked") Map<String,String> prompts=(Map<String,String>)loaded[0];
        @SuppressWarnings("unchecked") Map<String,String> talk=(Map<String,String>)loaded[1];
        PROMPTS=prompts;ASSASSINATION_TALK=talk;
    }
    static String key(String role){
        return role!=null && role.startsWith("SERVANT")?"SERVANT":role;
    }
    /** Full playbook text for this role; never empty for a valid role. */
    static String prompt(String role){
        String text=PROMPTS.get(key(role));
        if(text==null)throw new IllegalArgumentException("Unknown role: "+role);
        return text;
    }
    /** Task text for the public evil discussion before the assassination. */
    static String assassinationTalk(String role){
        return ASSASSINATION_TALK.getOrDefault(key(role),"公开说出你认为谁是梅林，并说清理由。");
    }
    private static Object[] load(){
        Path file=resolveFile();
        try{
            Object parsed=Json.parse(Files.readString(file,StandardCharsets.UTF_8));
            if(!(parsed instanceof Map<?,?> root) || !(root.get("roles") instanceof Map<?,?> roles))
                throw new IllegalArgumentException("身份攻略缺少 roles");
            LinkedHashMap<String,String> prompts=new LinkedHashMap<>();
            for(String role:ROLES){
                if(!(roles.get(role) instanceof Map<?,?> guide))throw new IllegalArgumentException("缺少身份攻略："+role);
                StringBuilder b=new StringBuilder("【身份攻略·").append(Game.roleName(role.equals("SERVANT")?"SERVANT_1":role)).append("】");
                if(!(guide.get("goal") instanceof String goal) || goal.isBlank())throw new IllegalArgumentException("缺少目标："+role);
                b.append("目标：").append(goal);
                for(String section:SECTIONS){
                    if(!(guide.get(section) instanceof List<?> items) || items.isEmpty())
                        throw new IllegalArgumentException("身份攻略缺少 "+section+"："+role);
                    b.append("\n").append(SECTION_TITLES.get(section)).append("：");
                    for(Object item:items){
                        if(!(item instanceof String line) || line.isBlank() || line.length()>300)
                            throw new IllegalArgumentException("身份攻略条目不合规："+role+" "+section);
                        b.append("\n- ").append(line);
                    }
                }
                b.append("\n这些是常见思路，不是固定剧本；结合局势和你的性格灵活使用。");
                prompts.put(role,b.toString());
            }
            LinkedHashMap<String,String> talk=new LinkedHashMap<>();
            if(root.get("assassinationTalk") instanceof Map<?,?> t)
                for(var e:t.entrySet())if(e.getKey() instanceof String k && e.getValue() instanceof String v)talk.put(k,v);
            return new Object[]{Collections.unmodifiableMap(prompts),Collections.unmodifiableMap(talk)};
        }catch(IOException e){throw new IllegalStateException("无法加载身份攻略："+file,e);}
    }
    private static Path resolveFile(){
        String explicit=System.getProperty("avalon.roleguides.file",System.getenv().getOrDefault("AVALON_ROLE_GUIDES_FILE",""));
        if(!explicit.isBlank())return Path.of(explicit).toAbsolutePath().normalize();
        Path cwd=Path.of("config","role_guides.json").toAbsolutePath();
        if(Files.isRegularFile(cwd))return cwd;
        try{
            Path classes=Path.of(RoleGuides.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path project=classes.resolve("../config/role_guides.json").normalize();
            if(Files.isRegularFile(project))return project;
        }catch(Exception ignored){}
        return cwd;
    }
}
