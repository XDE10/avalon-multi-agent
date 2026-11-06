package avalon;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** JSONL trace: never records tokens or Authorization headers. Disabled unless explicitly configured. */
final class AuditLog {
    private static final String FILE=System.getenv().getOrDefault("AVALON_AUDIT_FILE", "").trim();
    private static int game=0;
    private static final Set<String> SEEN_ACTION_FALLBACKS=new HashSet<>();
    private record ActionContext(String id, boolean external){}
    private static final ThreadLocal<ActionContext> ACTION=new ThreadLocal<>();
    static String newActionId(){return UUID.randomUUID().toString();}
    /** Outer game executor supplies an ID shared with its Future timeout fallback. */
    static <T> T withinAction(String id,java.util.function.Supplier<T> fn){
        ActionContext previous=ACTION.get();
        ACTION.set(new ActionContext(id,true));
        try{return fn.get();}
        finally{if(previous==null)ACTION.remove();else ACTION.set(previous);}
    }
    static String beginAction(){
        ActionContext old=ACTION.get();
        if(old!=null && old.external())return old.id();
        String id=newActionId();ACTION.set(new ActionContext(id,false));return id;
    }
    static String actionId(){ActionContext c=ACTION.get();return c==null?null:c.id();}

    private AuditLog(){}
    static synchronized void game(int n){
        if(game!=n){SEEN_ACTION_FALLBACKS.clear();game=n;}
    }
    static synchronized void record(Map<String,?> event){
        if(FILE.isBlank())return;
        LinkedHashMap<String,Object> row=new LinkedHashMap<>();
        row.put("timestamp",Instant.now().toString());
        row.put("game",game);
        row.putAll(event);
        if(!row.containsKey("action_id") && actionId()!=null &&
           ("model_call".equals(row.get("kind")) || "agent_fallback".equals(row.get("kind")) ||
            "model_validation_failure".equals(row.get("kind"))))row.put("action_id",actionId());
        // CompletableFuture.cancel() does not guarantee worker interruption.
        // Whichever path (Game coordinator or worker) reaches this synchronized writer first
        // records the single logical fallback for the action. Never double count.
        if("agent_fallback".equals(row.get("kind")) && row.get("action_id") instanceof String id &&
            !SEEN_ACTION_FALLBACKS.add(id))return;
        try {
            Path p=Path.of(FILE).toAbsolutePath();
            if(p.getParent()!=null)Files.createDirectories(p.getParent());
            Files.writeString(p,Json.stringify(row)+"\n",StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        }catch(Exception e){throw new IllegalStateException("AuditLog write failed: "+e.getClass().getSimpleName(),e);}
    }
}
