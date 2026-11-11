import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.ObjectMapper;

/** Starts a loopback-only backend with read-only DB connections; never submits a shared booking. */
class SmokeNeon {
    static String stage="configuration";
    static final Path ROOT=Path.of("").toAbsolutePath().normalize();
    static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    static final ObjectMapper JSON=new ObjectMapper();
    public static void main(String[] args) {
        try {
            Map<String,String> local=new HashMap<>();
            for(String line:Files.readAllLines(ROOT.resolve("local.neon.properties"))) {
                if(line.isBlank()||line.stripLeading().startsWith("#")) continue;
                int split=line.indexOf('='); if(split<1) throw new IllegalArgumentException();
                local.put(line.substring(0,split).trim(),line.substring(split+1));
            }
            String host=local.get("db.host").replace("-pooler.",".");
            if(!host.matches("[a-zA-Z0-9.-]+\\.neon\\.tech")||!local.get("db.name").matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException();
            for(boolean enabled:List.of(false,true)) smoke(local,host,enabled);
            System.out.println("Live read-only backend smoke checks passed. Shared parcel data was not changed; no booking/quote was submitted for persistence.");
        }catch(Throwable failure){
            System.err.println("Live smoke check stopped at "+stage+". Connection details, response data and exception text withheld.");
            System.exit(1);
        }
    }
    static HttpResponse<String> request(int port,String path,String body) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(5));
        if(body==null) builder.GET(); else builder.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        return HTTP.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
    static void expect(int port,String path,String body,int status,String code) throws Exception {
        var response=request(port,path,body);
        if(response.statusCode()!=status || (code!=null&&!code.equals(JSON.readTree(response.body()).path("code").asString()))) throw new IllegalStateException();
    }
    static void smoke(Map<String,String> local,String host,boolean enabled) throws Exception {
        Path work=ROOT.resolve("target/neon-smoke");Files.createDirectories(work);
        int port;
        try(var socket=new java.net.ServerSocket(0,1,InetAddress.getLoopbackAddress())) {port=socket.getLocalPort();}
        var command=new ArrayList<String>(List.of(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),"-jar",ROOT.resolve("target/backend-0.0.1-SNAPSHOT.jar").toString()));
        command.addAll(List.of("--server.address=127.0.0.1","--server.port="+port,
            "--spring.flyway.enabled=false","--spring.jpa.hibernate.ddl-auto=validate",
            "--spring.datasource.hikari.read-only=true","--spring.datasource.hikari.connection-init-sql=SET default_transaction_read_only=on",
            "--swiftdrop.delivery.persistence-enabled="+enabled,"--swiftdrop.delivery.outbox-enabled=false",
            "--spring.rabbitmq.dynamic=false","--management.health.rabbit.enabled=false",
            "--spring.jpa.show-sql=false","--logging.level.root=ERROR","--spring.main.banner-mode=off"));
        var builder=new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true)
            .redirectOutput(work.resolve(enabled?"customer-app.log":"legacy-app.log").toFile());
        var env=builder.environment();
        env.keySet().removeIf(key->key.startsWith("SPRING_")||key.startsWith("SWIFTDROP_")||List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS").contains(key));
        env.put("SPRING_CONFIG_LOCATION","classpath:/application.properties");
        env.put("SPRING_DATASOURCE_URL","jdbc:postgresql://"+host+":5432/"+local.get("db.name")+"?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory");
        env.put("SPRING_DATASOURCE_USERNAME",local.get("db.user"));env.put("SPRING_DATASOURCE_PASSWORD",local.get("db.password"));
        stage=enabled?"read-only customer-mode startup":"read-only legacy-mode startup";
        var process=builder.start();process.getOutputStream().close();
        try {
            boolean ready=false;
            for(int attempt=0;attempt<100&&process.isAlive();attempt++) {
                try {
                    var health=request(port,"/actuator/health",null);
                    if(health.statusCode()==200&&"UP".equals(JSON.readTree(health.body()).path("status").asString())) {ready=true;break;}
                }catch(Exception ignored){}
                Thread.sleep(500);
            }
            if(!ready) throw new IllegalStateException();
            stage=enabled?"customer-mode integration gates":"legacy read compatibility";
            String input="""
                {"pickupAddress":"Smoke fixture pickup","dropoffAddress":"Smoke fixture dropoff","parcel":{"weightKg":"1","dimensionsCm":{"length":"1","width":"1","height":"1"}}}
                """;
            expect(port,"/api/v1/customer/delivery-quotes",input,503,"AUTHENTICATION_UNAVAILABLE");
            expect(port,"/api/v1/delivery-estimates","{\"pickupCity\":\"Smoke pickup\",\"dropoffCity\":\"Smoke dropoff\",\"weightKg\":\"1\"}",503,"PRICING_UNAVAILABLE");
            if(enabled) {
                expect(port,"/api/parcels","{}",410,"LEGACY_CREATION_DISABLED");
                expect(port,"/api/parcels",null,503,"AUTHENTICATION_UNAVAILABLE");
                System.out.println("Read-only live customer mode: health UP; missing auth/pricing safely return 503; legacy creation returns 410.");
            }else{
                var response=request(port,"/api/parcels",null);
                var list=JSON.readTree(response.body());
                if(response.statusCode()!=200||!list.isArray()||list.size()!=1||!"PENDING".equals(list.get(0).path("status").asString())) throw new IllegalStateException();
                String tracking=list.get(0).path("trackingNumber").asString();
                expect(port,"/api/parcels/track/"+URLEncoder.encode(tracking,java.nio.charset.StandardCharsets.UTF_8),null,200,null);
                System.out.println("Read-only live legacy mode: health UP; original parcel list and tracking return 200; customer integration gates remain unavailable.");
            }
        }finally{
            process.destroy();if(!process.waitFor(15,TimeUnit.SECONDS)) process.destroyForcibly();
        }
    }
}
