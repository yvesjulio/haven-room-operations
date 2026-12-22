package rw.auca.rooms;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

public class App {
    private static final Gson JSON = new Gson();
    private static final RoomService SERVICE = new RoomService();
    private static final CommunicationService COMM = new CommunicationService();
    private static final Map<String,Session> SESSIONS = new ConcurrentHashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();
    private record Session(RoomService.User user, long expiresAt) {}
    public static void main(String[] args) throws Exception {
        try { SERVICE.bootstrapAdmin(); System.out.println("Oracle connection and schema: OK"); }
        catch(Exception e){System.err.println("STARTUP ERROR: "+e.getMessage());System.err.println("Run the SQL scripts and check DB_URL, DB_USER, DB_PASSWORD, ADMIN_PASSWORD.");return;}
        int port=Integer.parseInt(System.getenv().getOrDefault("PORT","8080"));
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",port),0);
        server.createContext("/api/",App::api);server.createContext("/",App::staticFile);
        server.setExecutor(Executors.newFixedThreadPool(8));server.start();
        System.out.println("Room Operations running at http://localhost:"+port);
    }
    private static void staticFile(HttpExchange ex) throws IOException {
        String path=ex.getRequestURI().getPath();if(path.equals("/"))path="/index.html";
        if(!Set.of("/index.html","/style.css","/app.js").contains(path)){send(ex,404,Map.of("error","Not found"));return;}
        try(InputStream in=App.class.getResourceAsStream("/public"+path)){
            if(in==null){send(ex,404,Map.of("error","Not found"));return;}
            byte[] bytes=in.readAllBytes();String mime=path.endsWith(".css")?"text/css":path.endsWith(".js")?"text/javascript":"text/html";
            ex.getResponseHeaders().set("Content-Type",mime+"; charset=utf-8");ex.getResponseHeaders().set("Cache-Control","no-store");ex.sendResponseHeaders(200,bytes.length);
            try(OutputStream out=ex.getResponseBody()){out.write(bytes);}
        }
    }
    private static void send(HttpExchange ex,int status,Object obj) throws IOException {
        byte[] bytes=JSON.toJson(obj).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control","no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options","nosniff");
        ex.sendResponseHeaders(status,bytes.length);try(OutputStream out=ex.getResponseBody()){out.write(bytes);}
    }
    private static JsonObject body(HttpExchange ex) throws IOException {
        if(ex.getRequestBody()==null)return new JsonObject();
        byte[] bytes=ex.getRequestBody().readNBytes(16000);
        if(bytes.length==16000)throw new IllegalArgumentException("Request too large");
        return JsonParser.parseString(new String(bytes,StandardCharsets.UTF_8)).getAsJsonObject();
    }
    private static String str(JsonObject o,String key){return o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsString().trim():"";}
    private static int integer(JsonObject o,String key){return Integer.parseInt(str(o,key));}
    private static void require(RoomService.User u,String...roles) throws RoomService.RuleException {
        if(u==null)throw new RoomService.RuleException("Please sign in");
        if(Arrays.stream(roles).noneMatch(r->r.equals(u.role())))throw new RoomService.RuleException("Your role cannot perform this action");
    }
    private static RoomService.User current(HttpExchange ex) {
        String cookie=ex.getRequestHeaders().getFirst("Cookie");if(cookie==null)return null;
        for(String piece:cookie.split(";")){String[] kv=piece.trim().split("=",2);
            if(kv.length==2 && kv[0].equals("sid")) {Session s=SESSIONS.get(kv[1]);if(s!=null&&s.expiresAt()>System.currentTimeMillis())return s.user();}
        }return null;
    }
    private static String token(){byte[] b=new byte[32];RANDOM.nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    private static void api(HttpExchange ex) throws IOException {
        try {
            String path=ex.getRequestURI().getPath();String method=ex.getRequestMethod();
            // All state-changing requests require a same-origin Origin or Referer when supplied.
            if(method.equals("POST")){
                String origin=ex.getRequestHeaders().getFirst("Origin");
                if(origin!=null && !origin.equals("http://localhost:"+ex.getLocalAddress().getPort()) && !origin.equals("http://127.0.0.1:"+ex.getLocalAddress().getPort())) {send(ex,403,Map.of("error","Cross-origin request blocked"));return;}
            }
            if(path.equals("/api/login")&&method.equals("POST")){
                JsonObject b=body(ex);RoomService.User u=SERVICE.login(str(b,"username"),str(b,"password"));String sid=token();
                SESSIONS.put(sid,new Session(u,System.currentTimeMillis()+8*60*60*1000L));
                ex.getResponseHeaders().add("Set-Cookie","sid="+sid+"; HttpOnly; SameSite=Strict; Path=/; Max-Age=28800");send(ex,200,u);return;
            }
            RoomService.User user=current(ex);
            if(path.equals("/api/me")&&method.equals("GET")){send(ex,200,user==null?Map.of("authenticated",false):user);return;}
            if(path.equals("/api/logout")&&method.equals("POST")){
                String cookie=ex.getRequestHeaders().getFirst("Cookie");if(cookie!=null)for(String part:cookie.split(";")){String[] kv=part.trim().split("=",2);if(kv.length==2&&kv[0].equals("sid"))SESSIONS.remove(kv[1]);}
                ex.getResponseHeaders().add("Set-Cookie","sid=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0");send(ex,200,Map.of("ok",true));return;
            }
            require(user,"ADMIN","RECEPTION","HOUSEKEEPING","INSPECTOR","TECHNICIAN","MANAGER");
            if(method.equals("GET") && path.equals("/api/staff")) {send(ex,200,COMM.staff());return;}
            if(method.equals("GET") && path.equals("/api/messages")) {send(ex,200,COMM.messages(user.id()));return;}
            if(method.equals("GET")){
                String table=switch(path){case "/api/rooms"->"rooms";case "/api/bookings"->"bookings";case "/api/tasks"->"tasks";case "/api/users"->"users";case "/api/audit"->"audit";default->"";};
                if(table.isEmpty()){send(ex,404,Map.of("error","Unknown API"));return;}
                if(table.equals("users")||table.equals("audit"))require(user,"ADMIN","MANAGER");
                send(ex,200,SERVICE.list(table));return;
            }
            if(!method.equals("POST")){send(ex,405,Map.of("error","Method not allowed"));return;}
            JsonObject b=body(ex);
            switch(path){
                case "/api/messages" -> {
                    String recipient=str(b,"recipientId");
                    if(recipient.equalsIgnoreCase("all")) {
                        int recipients=COMM.sendMessageToAll(user.id(),str(b,"message"));
                        send(ex,200,Map.of("ok",true,"recipientCount",recipients));
                        return;
                    }
                    COMM.sendMessage(user.id(),Integer.parseInt(recipient),str(b,"message"));
                }
                case "/api/assistant" -> {send(ex,200,Map.of("answer",COMM.assistant(str(b,"question"),user.role())));return;}
                case "/api/users" -> {require(user,"ADMIN");SERVICE.addUser(str(b,"username"),str(b,"name"),str(b,"role"),str(b,"password"));}
                case "/api/rooms" -> {require(user,"ADMIN");SERVICE.addRoom(str(b,"number"),str(b,"type"),Double.parseDouble(str(b,"rate")));}
                case "/api/bookings" -> {require(user,"RECEPTION","ADMIN");SERVICE.reserve(integer(b,"roomId"),str(b,"guest"),str(b,"phone"),str(b,"from"),str(b,"to"),user.id());}
                case "/api/booking-action" -> {require(user,"RECEPTION","ADMIN");SERVICE.bookingAction(integer(b,"bookingId"),str(b,"action"),user.id());}
                case "/api/maintenance" -> {require(user,"RECEPTION","ADMIN","MANAGER","HOUSEKEEPING","INSPECTOR");SERVICE.reportMaintenance(integer(b,"roomId"),str(b,"description"),user.id());}
                case "/api/task-complete" -> {require(user,"HOUSEKEEPING","INSPECTOR","TECHNICIAN","ADMIN");SERVICE.completeTask(integer(b,"taskId"),user.id(),user.role());}
                case "/api/inspection-fail" -> {require(user,"INSPECTOR","ADMIN");SERVICE.failInspection(integer(b,"taskId"),user.id(),str(b,"note"));}
                case "/api/task-assign" -> {require(user,"ADMIN","MANAGER");SERVICE.assignTask(integer(b,"taskId"),integer(b,"staffId"));}
                default -> {send(ex,404,Map.of("error","Unknown API"));return;}
            }
            send(ex,200,Map.of("ok",true));
        }catch(RoomService.RuleException e){send(ex,400,Map.of("error",e.getMessage()));}
        catch(IllegalArgumentException e){send(ex,400,Map.of("error","Invalid form value: "+e.getMessage()));}
        catch(Exception e){System.err.println("API ERROR: "+e);send(ex,500,Map.of("error","Database operation failed. Check terminal logs and Oracle connection."));}
    }
}
