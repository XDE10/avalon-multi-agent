package avalon;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** JDK built-in HTTP server. Loopback-only by default: no LAN multiplayer dependencies. */
public final class Server {
    private static final String CAPABILITY_HEADER="X-Avalon-Capability";
    private static final int HTTP_WORKERS=8;
    private static final int MAX_QUEUED_REQUESTS=32;
    private static final int MAX_FORM_BYTES=8192;
    private static final long BODY_READ_TIMEOUT_SECONDS=5;

    static {
        // HttpServer reads these settings at initialization.
        System.setProperty("sun.net.httpserver.maxReqTime",Long.toString(BODY_READ_TIMEOUT_SECONDS));
        System.setProperty("sun.net.httpserver.timerMillis","1000");
        // Closing a rejected exchange must not block while draining an unread request body.
        System.setProperty("sun.net.httpserver.drainAmount","0");
    }

    private final Semaphore bodyReadSlots=new Semaphore(HTTP_WORKERS/2);
    private final Game game=new Game();
    private final Path web;
    private final String apiCapability=randomCapability();
    private final String bootstrapCapability=randomCapability();
    private final AtomicBoolean bootstrapAvailable=new AtomicBoolean(true);
    public Server(Path web){this.web=web.toAbsolutePath().normalize();}
    public void serve(int requestedPort) throws IOException {
        HttpServer server=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),requestedPort),0);
        int port=server.getAddress().getPort();
        createContext(server,port,"/api/state", exchange -> {
            if(!exchange.getRequestMethod().equals("GET")){send(exchange,405,"application/json",Json.stringify(Map.of("error","Method not allowed")));return;}
            if(!authorizeApi(exchange,port,false))return;
            send(exchange,200,"application/json",Json.stringify(game.publishedState()));
        });
        createContext(server,port,"/api/action", exchange -> {
            if(!exchange.getRequestMethod().equals("POST")){send(exchange,405,"application/json",Json.stringify(Map.of("error","Method not allowed")));return;}
            if(!authorizeApi(exchange,port,true))return;
            try {
                String contentType=exchange.getRequestHeaders().getFirst("Content-Type");
                if(contentType==null || !contentType.toLowerCase().startsWith("application/x-www-form-urlencoded")) {
                    send(exchange,415,"application/json",Json.stringify(Map.of("error","Expected form data")));return;
                }
                if(!bodyReadSlots.tryAcquire()){
                    exchange.getResponseHeaders().set("Retry-After","1");
                    send(exchange,503,"application/json",Json.stringify(Map.of("error","Request body readers busy")));
                    return;
                }
                byte[] raw;
                try{raw=exchange.getRequestBody().readNBytes(MAX_FORM_BYTES+1);}
                finally{bodyReadSlots.release();}
                if(raw.length>MAX_FORM_BYTES){send(exchange,413,"application/json",Json.stringify(Map.of("error","Payload too large")));return;}
                Map<String,String> form=parseForm(new String(raw,StandardCharsets.UTF_8));
                String action=form.getOrDefault("action","");
                send(exchange,200,"application/json",Json.stringify(game.act(action,form)));
            }catch(Exception e){send(exchange,400,"application/json",Json.stringify(Map.of("error","Invalid request")));}
        });
        createContext(server,port,"/bootstrap/", exchange -> {
            if(!exchange.getRequestMethod().equals("GET")){send(exchange,405,"text/plain","Method not allowed");return;}
            String expected="/bootstrap/"+bootstrapCapability;
            if(!constantTimeEquals(exchange.getRequestURI().getRawPath(),expected)){
                send(exchange,404,"text/plain","Not found");return;
            }
            Path index=web.resolve("index.html");
            if(!Files.isRegularFile(index)){send(exchange,404,"text/plain","Not found");return;}
            if(!bootstrapAvailable.compareAndSet(true,false)){
                send(exchange,410,"text/plain","Private launch link already used");return;
            }
            String html=Files.readString(index,StandardCharsets.UTF_8);
            int head=html.indexOf("<head>");
            if(head<0){send(exchange,500,"text/plain","Invalid web application");return;}
            String meta="<meta name=\"avalon-capability\" content=\""+apiCapability+"\">";
            sendBytes(exchange,200,"text/html",(html.substring(0,head+6)+meta+html.substring(head+6)).getBytes(StandardCharsets.UTF_8));
        });
        createContext(server,port,"/", exchange -> {
            if(!exchange.getRequestMethod().equals("GET")){send(exchange,405,"text/plain","Method not allowed");return;}
            String path=exchange.getRequestURI().getPath();
            if(path.equals("/"))path="/index.html";
            Path file;
            try{file=web.resolve("."+path).normalize();}
            catch(InvalidPathException e){send(exchange,400,"text/plain","Invalid path");return;}
            if(!file.startsWith(web) || !Files.isRegularFile(file)){
                send(exchange,404,"text/plain","Not found");return;
            }
            String type=file.getFileName().toString().toLowerCase();
            String mime=type.endsWith(".html")?"text/html":type.endsWith(".css")?"text/css":type.endsWith(".js")?"text/javascript":type.endsWith(".png")?"image/png":type.endsWith(".webp")?"image/webp":type.endsWith(".svg")?"image/svg+xml":"application/octet-stream";
            byte[] bytes=Files.readAllBytes(file);
            exchange.getResponseHeaders().set("Content-Type",mime+(mime.startsWith("text/")?"; charset=UTF-8":""));
            securityHeaders(exchange);
            exchange.getResponseHeaders().set("Cache-Control","no-store");
            exchange.sendResponseHeaders(200,bytes.length);
            try(OutputStream output=exchange.getResponseBody()){output.write(bytes);}
        });
        server.setExecutor(new ThreadPoolExecutor(HTTP_WORKERS,HTTP_WORKERS,0L,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(MAX_QUEUED_REQUESTS)));
        server.start();
        System.out.println("Avalon single-player private launch URL: http://127.0.0.1:"+port+"/bootstrap/"+bootstrapCapability);
        System.out.println("关闭：Ctrl+C  ·  Java 17+  ·  单人 + 五 AI");
    }
    private static void createContext(HttpServer server,int port,String path,HttpHandler handler){
        server.createContext(path,exchange -> {
            if(!isAllowedHost(exchange.getRequestHeaders().get("Host"),port)){
                send(exchange,400,"application/json",Json.stringify(Map.of("error","Invalid Host header")));
                return;
            }
            handler.handle(exchange);
        });
    }
    private boolean authorizeApi(HttpExchange x,int port,boolean requireOrigin)throws IOException{
        String host=x.getRequestHeaders().getFirst("Host");
        String origin=x.getRequestHeaders().getFirst("Origin");
        if((requireOrigin && origin==null) || (origin!=null && (!isAllowedOrigin(origin,port)
            || !normalizedAuthority(origin.substring(7),port).equalsIgnoreCase(normalizedAuthority(host,port))))){
            send(x,403,"application/json",Json.stringify(Map.of("error","Cross-origin request denied")));return false;
        }
        String fetchSite=x.getRequestHeaders().getFirst("Sec-Fetch-Site");
        String fetchMode=x.getRequestHeaders().getFirst("Sec-Fetch-Mode");
        String fetchDest=x.getRequestHeaders().getFirst("Sec-Fetch-Dest");
        if((fetchSite!=null && !fetchSite.equals("same-origin"))
            || (fetchMode!=null && !fetchMode.equals("cors") && !fetchMode.equals("same-origin"))
            || (fetchDest!=null && !fetchDest.equals("empty"))){
            send(x,403,"application/json",Json.stringify(Map.of("error","Cross-site request denied")));return false;
        }
        String supplied=x.getRequestHeaders().getFirst(CAPABILITY_HEADER);
        if(!constantTimeEquals(supplied,apiCapability)){
            send(x,401,"application/json",Json.stringify(Map.of("error","API capability required")));return false;
        }
        return true;
    }
    static boolean isAllowedHost(List<String> hosts,int port){
        return hosts!=null && hosts.size()==1 && allowedAuthority(hosts.get(0),port);
    }
    static boolean isAllowedOrigin(String origin,int port){
        return origin.regionMatches(true,0,"http://",0,7) && allowedAuthority(origin.substring(7),port);
    }
    private static boolean allowedAuthority(String authority,int port){
        String host=normalizedAuthority(authority,port).toLowerCase(Locale.ROOT);
        String suffix=port==80?"":":"+port;
        return host.equals("127.0.0.1"+suffix) || host.equals("localhost"+suffix) || host.equals("[::1]"+suffix);
    }
    private static String normalizedAuthority(String authority,int port){
        return port==80 && authority.endsWith(":80")?authority.substring(0,authority.length()-3):authority;
    }
    private static boolean constantTimeEquals(String supplied,String expected){
        if(supplied==null)return false;
        return MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),expected.getBytes(StandardCharsets.UTF_8));
    }
    private static String randomCapability(){
        byte[] bytes=new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static Map<String,String> parseForm(String input){
        HashMap<String,String> m=new HashMap<>();
        for(String pair:input.split("&")){
            if(pair.isEmpty())continue;
            String[] p=pair.split("=",2);
            String key=URLDecoder.decode(p[0],StandardCharsets.UTF_8);
            String val=URLDecoder.decode(p.length==2?p[1]:"",StandardCharsets.UTF_8);
            m.put(key,val);
        }
        return m;
    }
    private static void send(HttpExchange x,int code,String type,String content)throws IOException{
        sendBytes(x,code,type,content.getBytes(StandardCharsets.UTF_8));
    }
    private static void sendBytes(HttpExchange x,int code,String type,byte[] bytes)throws IOException{
        x.getResponseHeaders().set("Content-Type",type+"; charset=UTF-8");
        x.getResponseHeaders().set("Cache-Control","no-store");
        securityHeaders(x);
        x.sendResponseHeaders(code,bytes.length);
        try(OutputStream out=x.getResponseBody()){out.write(bytes);}
    }
    private static void securityHeaders(HttpExchange x){
        x.getResponseHeaders().set("X-Content-Type-Options","nosniff");
        x.getResponseHeaders().set("X-Frame-Options","DENY");
        x.getResponseHeaders().set("Referrer-Policy","no-referrer");
        x.getResponseHeaders().set("Content-Security-Policy","default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'");
    }
    public static void main(String[] args)throws Exception{
        int port=args.length>0?Integer.parseInt(args[0]):8765;
        Path dir=Path.of(System.getProperty("avalon.web","web"));
        new Server(dir).serve(port);
    }
}
