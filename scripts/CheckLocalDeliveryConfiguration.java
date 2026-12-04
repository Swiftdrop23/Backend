import java.nio.file.*;
import java.util.*;
import java.sql.*;
import java.net.*;
import org.springframework.core.env.*;

/** Prints classification/booleans only; never prints properties, credentials or connection errors. */
class CheckLocalDeliveryConfiguration {
    public static void main(String[] args) {
        java.util.logging.LogManager.getLogManager().reset();
        try {
            Properties base=new Properties(),local=new Properties();
            try(var reader=Files.newBufferedReader(Path.of("src/main/resources/application.properties"))){base.load(reader);}
            try(var reader=Files.newBufferedReader(Path.of("local.properties"))){local.load(reader);}
            var environment=new StandardEnvironment();
            environment.getPropertySources().addLast(new PropertiesPropertySource("application",base));
            environment.getPropertySources().addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new PropertiesPropertySource("local",local));
            Map<String,String> shared=new HashMap<>();
            for(String line:Files.readAllLines(Path.of("local.neon.properties"))){
                if(line.isBlank()||line.stripLeading().startsWith("#"))continue;
                int split=line.indexOf('=');if(split>0)shared.put(line.substring(0,split).trim(),line.substring(split+1));
            }
            String url=environment.getRequiredProperty("spring.datasource.url");
            String user=environment.getRequiredProperty("spring.datasource.username");
            String password=environment.getRequiredProperty("spring.datasource.password");
            URI uri=URI.create(url.replaceFirst("^jdbc:",""));
            boolean target=Objects.equals(uri.getHost().replace("-pooler.","."),shared.get("db.host").replace("-pooler.","."))
                && Objects.equals(uri.getPath(),"/"+shared.get("db.name"));
            System.out.println("Runtime datasource targets shared Neon: "+target);
            System.out.println("Runtime database credentials supplied: "+(!user.isBlank()&&!password.isBlank()));
            System.out.println("Backend uses frontend proxy port 8080: "+(environment.getProperty("server.port",Integer.class,8080)==8080));
            System.out.println("Migrations enabled: "+environment.getProperty("spring.flyway.enabled",Boolean.class,false));
            System.out.println("Hibernate validation only: "+"validate".equals(environment.getProperty("spring.jpa.hibernate.ddl-auto")));
            System.out.println("Delivery persistence enabled: "+environment.getProperty("swiftdrop.delivery.persistence-enabled",Boolean.class,false));
            System.out.println("Quote lifetime supplied: "+!environment.getProperty("swiftdrop.delivery.quote-validity","").isBlank());
            if(!target) {System.out.println("Datasource probe skipped because it does not target the verified shared database.");return;}
            Properties jdbc=new Properties();jdbc.setProperty("user",user);jdbc.setProperty("password",password);
            jdbc.setProperty("sslmode","verify-full");jdbc.setProperty("sslfactory","org.postgresql.ssl.DefaultJavaSSLFactory");
            jdbc.setProperty("connectTimeout","10");jdbc.setProperty("socketTimeout","10");
            // Use the runtime credentials/destination, with verified TLS and no URL-supplied secret arguments.
            String checkedUrl="jdbc:postgresql://"+uri.getHost()+":"+(uri.getPort()<0?5432:uri.getPort())+uri.getPath();
            try(Connection connection=DriverManager.getConnection(checkedUrl,jdbc)){
                connection.setReadOnly(true);connection.setAutoCommit(false);
                try(Statement statement=connection.createStatement();ResultSet rows=statement.executeQuery("SELECT current_setting('transaction_read_only'),version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1")){
                    if(!rows.next()||!"on".equals(rows.getString(1))||Integer.parseInt(rows.getString(2))<5)throw new IllegalStateException();
                }
                boolean permitted=true;
                Map<String,List<String>> requiredPrivileges=Map.of(
                    "parcels",List.of("SELECT","INSERT","UPDATE"),
                    "delivery_quotes",List.of("SELECT","INSERT","UPDATE"),
                    "parcel_confirmations",List.of("SELECT","INSERT"),
                    "delivery_outbox",List.of("SELECT","INSERT","UPDATE"),
                    "delivery_zones",List.of("SELECT"),
                    "delivery_pricing_rules",List.of("SELECT"));
                for(var entry:requiredPrivileges.entrySet()) {
                    for(String privilege:entry.getValue()) {
                        try(PreparedStatement check=connection.prepareStatement("SELECT has_table_privilege(current_user,?,?)")) {
                            check.setString(1,"public."+entry.getKey());check.setString(2,privilege);
                            try(ResultSet rows=check.executeQuery()) {
                                if(!rows.next()||!rows.getBoolean(1)) {
                                    permitted=false;System.out.println("Missing runtime privilege: "+entry.getKey()+" "+privilege);
                                }
                            }
                        }
                    }
                }
                try(Statement check=connection.createStatement();ResultSet rows=check.executeQuery("SELECT has_sequence_privilege(current_user,pg_get_serial_sequence('public.parcels','id'),'USAGE') OR has_sequence_privilege(current_user,pg_get_serial_sequence('public.parcels','id'),'UPDATE')")) {
                    if(!rows.next()||!rows.getBoolean(1)) {permitted=false;System.out.println("Missing runtime privilege: parcel identity sequence use");}
                }
                System.out.println("Runtime storage/locking privileges available: "+permitted+" (checked without writing)");
                connection.rollback();
            }
            System.out.println("Read-only runtime credential probe: PASS; Flyway version 5 or newer visible, including pricing-table read access.");
        }catch(SQLException failure){
            System.out.println("Read-only runtime credential probe: FAILED; SQLSTATE="+failure.getSQLState()+". Credentials and exception text withheld.");
            System.exit(1);
        }catch(Exception failure){
            System.out.println("Configuration check could not complete; property values and exception text withheld.");System.exit(1);
        }
    }
}
