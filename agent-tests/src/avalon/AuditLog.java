package avalon;

import java.nio.file.*;
import java.nio.file.attribute.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** JSONL trace: never records tokens or Authorization headers. Disabled unless explicitly configured. */
final class AuditLog {
    private static final String FILE=System.getenv().getOrDefault("AVALON_AUDIT_FILE", "").trim();
    private static final Set<PosixFilePermission> PRIVATE_DIRECTORY=PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> PRIVATE_FILE=PosixFilePermissions.fromString("rw-------");
    private static final Set<AclEntryPermission> DIRECTORY_MUTATION=EnumSet.of(
        AclEntryPermission.WRITE_DATA,AclEntryPermission.APPEND_DATA,AclEntryPermission.WRITE_NAMED_ATTRS,
        AclEntryPermission.DELETE_CHILD,AclEntryPermission.WRITE_ATTRIBUTES,AclEntryPermission.DELETE,
        AclEntryPermission.WRITE_ACL,AclEntryPermission.WRITE_OWNER);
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
    private enum PermissionModel {POSIX,ACL}
    private static PermissionModel permissionModel(Path path) throws java.io.IOException {
        FileStore store=Files.getFileStore(path);
        if(store.supportsFileAttributeView(PosixFileAttributeView.class))return PermissionModel.POSIX;
        if(store.supportsFileAttributeView(AclFileAttributeView.class))return PermissionModel.ACL;
        throw new java.io.IOException("audit filesystem has no enforceable owner-only permissions");
    }
    private static UserPrincipal currentUser(Path path) throws java.io.IOException {
        String name=System.getProperty("user.name","").trim();
        if(name.isEmpty())throw new java.io.IOException("current user is unavailable");
        return path.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(name);
    }
    private static BasicFileAttributes safeAttributes(Path path) throws java.io.IOException {
        BasicFileAttributes attributes=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(attributes.isSymbolicLink() || attributes.isOther())
            throw new java.io.IOException("audit path must not contain links or reparse points: "+path);
        if("\\".equals(path.getFileSystem().getSeparator()) &&
           !path.toRealPath(LinkOption.NOFOLLOW_LINKS).equals(path.toRealPath()))
            throw new java.io.IOException("audit path must not contain links or reparse points: "+path);
        return attributes;
    }
    private static BasicFileAttributes attributesIfPresent(Path path) throws java.io.IOException {
        try{return safeAttributes(path);}catch(NoSuchFileException e){return null;}
    }
    private static boolean trustedWindowsPrincipal(Path path,UserPrincipal principal){
        UserPrincipalLookupService lookup=path.getFileSystem().getUserPrincipalLookupService();
        for(String name:List.of("NT AUTHORITY\\SYSTEM","BUILTIN\\Administrators","NT SERVICE\\TrustedInstaller")){
            try{if(principal.equals(lookup.lookupPrincipalByName(name)))return true;}catch(java.io.IOException ignored){}
            try{if(principal.equals(lookup.lookupPrincipalByGroupName(name)))return true;}catch(java.io.IOException ignored){}
        }
        return false;
    }
    private static boolean trustedPosixOwner(Path path,UserPrincipal owner,UserPrincipal user){
        if(owner.equals(user))return true;
        try{return ((Number)Files.getAttribute(path,"unix:uid",LinkOption.NOFOLLOW_LINKS)).longValue()==0L;}
        catch(Exception ignored){return false;}
    }
    private static void verifySecureDirectory(Path path) throws java.io.IOException {
        if(!safeAttributes(path).isDirectory())throw new java.io.IOException("audit parent is not a directory: "+path);
        UserPrincipal user=currentUser(path);
        if(permissionModel(path)==PermissionModel.POSIX){
            PosixFileAttributes attributes=Files.readAttributes(path,PosixFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!trustedPosixOwner(path,attributes.owner(),user))
                throw new java.io.IOException("audit directory has an untrusted owner: "+path);
            Set<PosixFilePermission> permissions=attributes.permissions();
            if(permissions.contains(PosixFilePermission.GROUP_WRITE) || permissions.contains(PosixFilePermission.OTHERS_WRITE)){
                int mode;
                try{mode=((Number)Files.getAttribute(path,"unix:mode",LinkOption.NOFOLLOW_LINKS)).intValue();}
                catch(Exception e){throw new java.io.IOException("writable audit directory has no verifiable sticky bit: "+path,e);}
                if((mode&01000)==0)throw new java.io.IOException("audit directory is writable by another account: "+path);
            }
            return;
        }
        AclFileAttributeView view=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
        UserPrincipal owner=view.getOwner();
        if(!owner.equals(user) && !trustedWindowsPrincipal(path,owner))
            throw new java.io.IOException("audit directory has an untrusted owner: "+path);
        for(AclEntry entry:view.getAcl()){
            if(entry.type()!=AclEntryType.ALLOW || entry.flags().contains(AclEntryFlag.INHERIT_ONLY) ||
               entry.principal().equals(owner) || entry.principal().equals(user) ||
               trustedWindowsPrincipal(path,entry.principal()))continue;
            if(!Collections.disjoint(entry.permissions(),DIRECTORY_MUTATION))
                throw new java.io.IOException("audit directory is mutable by another account: "+path);
        }
    }
    private static List<AclEntry> ownerAcl(UserPrincipal owner){
        return List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
            .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build());
    }
    private static FileAttribute<List<AclEntry>> ownerAclAttribute(UserPrincipal owner){
        List<AclEntry> acl=ownerAcl(owner);
        return new FileAttribute<>(){
            public String name(){return "acl:acl";}
            public List<AclEntry> value(){return acl;}
        };
    }
    private static void verifyOwnerOnlyAcl(Path path,UserPrincipal owner) throws java.io.IOException {
        AclFileAttributeView view=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
        if(view==null || !view.getOwner().equals(owner))throw new java.io.IOException("audit path owner changed: "+path);
        List<AclEntry> acl=view.getAcl();
        if(acl.size()!=1 || acl.get(0).type()!=AclEntryType.ALLOW || !acl.get(0).principal().equals(owner) ||
           !acl.get(0).permissions().containsAll(EnumSet.allOf(AclEntryPermission.class)))
            throw new java.io.IOException("audit path ACL is not owner-only: "+path);
    }
    private static void hardenCreatedDirectory(Path path) throws java.io.IOException {
        UserPrincipal user=currentUser(path);
        if(permissionModel(path)==PermissionModel.POSIX){
            PosixFileAttributes attributes=Files.readAttributes(path,PosixFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!attributes.owner().equals(user))throw new java.io.IOException("new audit directory has wrong owner: "+path);
            Files.setPosixFilePermissions(path,PRIVATE_DIRECTORY);
            if(!Files.readAttributes(path,PosixFileAttributes.class,LinkOption.NOFOLLOW_LINKS).permissions().equals(PRIVATE_DIRECTORY))
                throw new java.io.IOException("new audit directory is not mode 0700: "+path);
            return;
        }
        AclFileAttributeView view=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
        if(view==null || !view.getOwner().equals(user))throw new java.io.IOException("new audit directory has wrong owner: "+path);
        view.setAcl(ownerAcl(user));
        verifyOwnerOnlyAcl(path,user);
    }
    private static void createPrivateDirectory(Path path) throws java.io.IOException {
        Path parent=path.getParent();
        if(parent==null)throw new java.io.IOException("audit directory has no parent: "+path);
        if(permissionModel(parent)==PermissionModel.POSIX)
            Files.createDirectory(path,PosixFilePermissions.asFileAttribute(PRIVATE_DIRECTORY));
        else Files.createDirectory(path,ownerAclAttribute(currentUser(parent)));
        hardenCreatedDirectory(path);
    }
    private static void prepareParent(Path parent) throws java.io.IOException {
        Path current=parent.getRoot();
        if(current==null)throw new java.io.IOException("audit path must be absolute");
        verifySecureDirectory(current);
        for(Path part:parent){
            current=current.resolve(part);
            BasicFileAttributes attributes=attributesIfPresent(current);
            if(attributes==null){
                try{createPrivateDirectory(current);}catch(FileAlreadyExistsException ignored){}
                attributes=safeAttributes(current);
            }
            if(!attributes.isDirectory())throw new java.io.IOException("audit parent is not a directory: "+current);
            verifySecureDirectory(current);
        }
    }
    private static void hardenPrivateFile(Path path) throws java.io.IOException {
        if(!safeAttributes(path).isRegularFile())throw new java.io.IOException("audit destination is not a regular file: "+path);
        UserPrincipal user=currentUser(path);
        if(permissionModel(path)==PermissionModel.POSIX){
            PosixFileAttributes attributes=Files.readAttributes(path,PosixFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!attributes.owner().equals(user))throw new java.io.IOException("audit file is owned by another account: "+path);
            Files.setPosixFilePermissions(path,PRIVATE_FILE);
            if(!Files.readAttributes(path,PosixFileAttributes.class,LinkOption.NOFOLLOW_LINKS).permissions().equals(PRIVATE_FILE))
                throw new java.io.IOException("audit file is not mode 0600: "+path);
            return;
        }
        AclFileAttributeView view=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);
        if(view==null || !view.getOwner().equals(user))throw new java.io.IOException("audit file is owned by another account: "+path);
        view.setAcl(ownerAcl(user));
        verifyOwnerOnlyAcl(path,user);
    }
    private static void prepareFile(Path path) throws java.io.IOException {
        BasicFileAttributes attributes=attributesIfPresent(path);
        if(attributes==null){
            try{
                if(permissionModel(path.getParent())==PermissionModel.POSIX)
                    Files.createFile(path,PosixFilePermissions.asFileAttribute(PRIVATE_FILE));
                else Files.createFile(path,ownerAclAttribute(currentUser(path.getParent())));
            }catch(FileAlreadyExistsException ignored){}
        }
        hardenPrivateFile(path);
    }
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
            Path p=Path.of(FILE).toAbsolutePath().normalize();
            if(p.getParent()==null)throw new java.io.IOException("audit path must name a file");
            prepareParent(p.getParent());
            prepareFile(p);
            Files.writeString(p,Json.stringify(row)+"\n",StandardCharsets.UTF_8,
                StandardOpenOption.WRITE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
        }catch(Exception e){throw new IllegalStateException("AuditLog write failed: "+e.getClass().getSimpleName(),e);}
    }
}
