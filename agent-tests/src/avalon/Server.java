package avalon;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** JDK built-in HTTP server. Loopback-only by default: no LAN multiplayer dependencies. */
public final class Server {
    private final Game game=new Game();
    private final Path web;
    public Server(Path web){this.web=web.toAbsolutePath().normalize();}
    public void serve(int port) throws IOException {
        HttpServer server=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),port),0);
        createContext(server,"/api/state",port,exchange -> {
            if(!exchange.getRequestMethod().equals("GET")){send(exchange,405,"application/json",Json.stringify(Map.of("error","Method not allowed")));return;}
            send(exchange,200,"application/json",Json.stringify(game.publishedState()));
        });
        createContext(server,"/api/action",port,exchange -> {
            if(!exchange.getRequestMethod().equals("POST")){send(exchange,405,"application/json",Json.stringify(Map.of("error","Method not allowed")));return;}
            try {
                // Cross-site form POST to localhost must not be allowed to change the game.
                String origin=exchange.getRequestHeaders().getFirst("Origin");
                if(origin!=null && !isAllowedOrigin(origin,port)){
                    send(exchange,403,"application/json",Json.stringify(Map.of("error","Cross-origin action denied")));return;
                }
                String contentType=exchange.getRequestHeaders().getFirst("Content-Type");
                if(contentType==null || !contentType.toLowerCase().startsWith("application/x-www-form-urlencoded")) {
                    send(exchange,415,"application/json",Json.stringify(Map.of("error","Expected form data")));return;
                }
                byte[] raw=exchange.getRequestBody().readNBytes(8193);
                if(raw.length>8192){send(exchange,413,"application/json",Json.stringify(Map.of("error","Payload too large")));return;}
                Map<String,String> form=parseForm(new String(raw,StandardCharsets.UTF_8));
                String action=form.getOrDefault("action","");
                send(exchange,200,"application/json",Json.stringify(game.act(action,form)));
            }catch(Exception e){send(exchange,400,"application/json",Json.stringify(Map.of("error","Invalid request")));}
        });
        createContext(server,"/",port,exchange -> {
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
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("Avalon single-player running: http://127.0.0.1:"+port+"/");
        System.out.println("关闭：Ctrl+C  ·  Java 17+  ·  单人 + 五 AI");
    }
    private static void createContext(HttpServer server,String path,int port,HttpHandler handler){
        server.createContext(path,exchange -> {
            if(!isAllowedHost(exchange.getRequestHeaders().get("Host"),port)){
                send(exchange,400,"application/json",Json.stringify(Map.of("error","Invalid Host header")));return;
            }
            handler.handle(exchange);
        });
    }
    static boolean isAllowedHost(List<String> hosts,int port){
        return hosts!=null && hosts.size()==1 && allowedAuthorities(port).contains(hosts.get(0).toLowerCase(Locale.ROOT));
    }
    static boolean isAllowedOrigin(String origin,int port){
        return allowedOrigins(port).contains(origin.toLowerCase(Locale.ROOT));
    }
    private static Set<String> allowedAuthorities(int port){
        return Set.of("127.0.0.1:"+port,"localhost:"+port,"[::1]:"+port);
    }
    private static Set<String> allowedOrigins(int port){
        return Set.of("http://127.0.0.1:"+port,"http://localhost:"+port,"http://[::1]:"+port);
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
        byte[] bytes=content.getBytes(StandardCharsets.UTF_8);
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
