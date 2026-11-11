import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.Certificate;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Event;
import org.flywaydb.core.api.callback.Context;

/** Explicit operator tool, never called by API startup or tests. Secrets are read only from an ignored file. */
class ManageNeonMigration {
    static final Path ROOT = Path.of("").toAbsolutePath().normalize();
    static final Path POINTER = ROOT.resolve(".local-backups/neon-migration-current.txt");
    static final Path PG = Path.of("C:/Program Files/PostgreSQL/18/bin");
    static final String LOCAL_USER = "swiftdrop_test";
    static final String LOCAL_ROOT = "jdbc:postgresql://127.0.0.1:55439/";
    static String stage = "configuration";
    static Map<String,String> secrets;
    static Properties manifest;
    static Path backup;

    public static void main(String[] args) {
        java.util.logging.LogManager.getLogManager().reset();
        try {
            secrets = credentials();
            switch (args.length == 1 ? args[0] : "") {
                case "backup" -> backup();
                case "rehearse" -> rehearse();
                case "apply" -> apply();
                case "verify" -> verify();
                default -> throw new IllegalArgumentException();
            }
        } catch (Throwable failure) {
            String state = "";
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql) { state = "; SQLSTATE=" + sql.getSQLState(); break; }
            }
            System.err.println("Operation stopped at " + stage + state + ". Exception/connection details withheld. Inspect protected local recovery artifacts before retrying.");
            System.exit(1);
        }
    }

    static Map<String,String> credentials() throws Exception {
        Map<String,String> result = new HashMap<>();
        for (String line : Files.readAllLines(ROOT.resolve("local.neon.properties"), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            int split = line.indexOf('=');
            if (split <= 0) throw new IllegalArgumentException();
            result.put(line.substring(0,split).trim(),line.substring(split+1));
        }
        for (String key : List.of("db.host","db.name","db.user","db.password")) {
            if (!result.containsKey(key) || result.get(key).isBlank() || result.get(key).contains("<")) throw new IllegalArgumentException();
        }
        String host = result.get("db.host").trim().replace("-pooler.", ".");
        if (!host.matches("[a-zA-Z0-9.-]+\\.neon\\.tech") || !result.get("db.name").matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException();
        result.put("direct.host", host);
        return result;
    }

    static String url() { return "jdbc:postgresql://" + secrets.get("direct.host") + ":5432/" + secrets.get("db.name"); }
    static Properties connectionProperties() {
        Properties p = new Properties();
        p.setProperty("user",secrets.get("db.user")); p.setProperty("password",secrets.get("db.password"));
        p.setProperty("sslmode","verify-full"); p.setProperty("sslfactory","org.postgresql.ssl.DefaultJavaSSLFactory");
        p.setProperty("connectTimeout","15"); p.setProperty("socketTimeout","90");
        p.setProperty("ApplicationName","swiftdrop-reviewed-migration");
        return p;
    }
    static Connection shared(boolean readOnly) throws Exception {
        Connection connection = DriverManager.getConnection(url(),connectionProperties());
        connection.setReadOnly(readOnly); connection.setAutoCommit(false);
        connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        try (Statement s = connection.createStatement()) {
            s.execute("SET LOCAL statement_timeout='60s'; SET LOCAL lock_timeout='5s'; SET LOCAL timezone='UTC'; SET LOCAL datestyle='ISO, YMD'");
        }
        return connection;
    }
    static String scalar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            if (!r.next()) throw new SQLException("Missing result");
            return r.getString(1);
        }
    }
    static String hash(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    static String dataHash(Connection c) throws Exception {
        return hash(scalar(c,"SELECT coalesce(jsonb_agg(to_jsonb(p) ORDER BY id)::text,'[]') FROM public.parcels p").getBytes(StandardCharsets.UTF_8));
    }
    static String migrationHash() throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        var directory = ROOT.resolve("src/main/resources/db/migration");
        try (var files = Files.list(directory)) {
            for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted().toList()) {
                digest.update(file.getFileName().toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(file));
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    static String identity() throws Exception { return hash((url()+"|"+secrets.get("db.user")).getBytes(StandardCharsets.UTF_8)); }
    static void save() throws Exception {
        try (var output = Files.newOutputStream(backup.resolve("recovery.properties"))) { manifest.store(output,"No credentials or parcel details"); }
    }
    static void load() throws Exception {
        backup = Path.of(Files.readString(POINTER).trim()).toAbsolutePath().normalize();
        if (!backup.startsWith(ROOT.resolve(".local-backups")) || !Files.isDirectory(backup)) throw new IllegalArgumentException();
        manifest = new Properties();
        try (var input = Files.newInputStream(backup.resolve("recovery.properties"))) { manifest.load(input); }
        if (!identity().equals(manifest.getProperty("targetIdentity")) || !migrationHash().equals(manifest.getProperty("migrationHash"))) throw new IllegalStateException();
        if (!hash(Files.readAllBytes(backup.resolve("before.dump"))).equals(manifest.getProperty("archiveHash"))) throw new IllegalStateException();
    }

    static void preflight(Connection c, boolean baselined) throws Exception {
        if (scalar(c,"SELECT to_regclass('public.parcels')::text") == null) throw new IllegalStateException();
        String tables = scalar(c,"SELECT string_agg(tablename,',' ORDER BY tablename) FROM pg_tables WHERE schemaname='public'");
        if (!(baselined ? "flyway_schema_history,parcels" : "parcels").equals(tables)) throw new IllegalStateException();
        String columns = scalar(c,"SELECT string_agg(column_name||':'||data_type||':'||is_nullable,',' ORDER BY ordinal_position) FROM information_schema.columns WHERE table_schema='public' AND table_name='parcels'");
        String expected = "id:bigint:NO,created_at:timestamp without time zone:YES,receiver_address:character varying:NO,receiver_name:character varying:NO,sender_name:character varying:NO,status:character varying:NO,tracking_number:character varying:NO";
        if (!expected.equals(columns)) throw new IllegalStateException();
        if (!"3".equals(scalar(c,"SELECT count(*)::text FROM information_schema.columns WHERE table_schema='public' AND table_name='parcels' AND column_name IN ('receiver_address','receiver_name','sender_name') AND character_maximum_length=255"))) throw new IllegalStateException();
        if (!"YES".equals(scalar(c,"SELECT is_identity FROM information_schema.columns WHERE table_schema='public' AND table_name='parcels' AND column_name='id'"))) throw new IllegalStateException();
        if (!"1".equals(scalar(c,"SELECT count(*)::text FROM pg_constraint WHERE conrelid='public.parcels'::regclass AND conname='parcels_status_check' AND convalidated"))) throw new IllegalStateException();
        String check = scalar(c,"SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid='public.parcels'::regclass AND conname='parcels_status_check'");
        var states = new TreeSet<String>();
        var matcher = java.util.regex.Pattern.compile("'([A-Z_]+)'").matcher(check);
        while (matcher.find()) states.add(matcher.group(1));
        if (!states.equals(new TreeSet<>(List.of("PENDING","PICKED_UP","IN_TRANSIT","OUT_FOR_DELIVERY","DELIVERED","CANCELLED")))) throw new IllegalStateException();
        if (!baselined && !"0".equals(scalar(c,"SELECT count(*)::text FROM information_schema.tables WHERE table_name='flyway_schema_history'"))) throw new IllegalStateException();
    }
    static void assertData(Connection c) throws Exception {
        if (!manifest.getProperty("parcelHash").equals(dataHash(c)) || !manifest.getProperty("parcelCount").equals(scalar(c,"SELECT count(*)::text FROM public.parcels"))) throw new IllegalStateException();
        if (!manifest.getProperty("sequence").equals(scalar(c,"SELECT pg_get_serial_sequence('public.parcels','id')"))) throw new IllegalStateException();
    }
    static Map<String,String> pgEnvironment(boolean local, String database) {
        Map<String,String> env = new HashMap<>();
        env.put("PGHOST",local ? "127.0.0.1" : secrets.get("direct.host"));
        env.put("PGPORT",local ? "55439" : "5432");
        env.put("PGUSER",local ? LOCAL_USER : secrets.get("db.user"));
        env.put("PGDATABASE",database);
        env.put("PGCONNECT_TIMEOUT","15");
        if (local) env.put("PGSSLMODE","disable");
        else {
            env.put("PGPASSWORD",secrets.get("db.password")); env.put("PGSSLMODE","verify-full");
            env.put("PGSSLROOTCERT",backup.resolve("trusted-roots.pem").toString());
            env.put("PGOPTIONS","-c default_transaction_read_only=on -c statement_timeout=60000 -c lock_timeout=5000");
        }
        return env;
    }
    static int command(List<String> args, Map<String,String> env, String log) throws Exception {
        var builder = new ProcessBuilder(args).redirectErrorStream(true).redirectOutput(backup.resolve(log).toFile());
        builder.environment().keySet().removeIf(key -> key.toUpperCase(Locale.ROOT).startsWith("PG"));
        builder.environment().putAll(env);
        var process = builder.start(); process.getOutputStream().close();
        if (!process.waitFor(120,TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IllegalStateException(); }
        return process.exitValue();
    }
    static void roots() throws Exception {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        try (var input=Files.newInputStream(Path.of(System.getProperty("java.home"),"lib","security","cacerts"))) { trust.load(input,"changeit".toCharArray()); }
        StringBuilder pem=new StringBuilder();
        for (var aliases=trust.aliases();aliases.hasMoreElements();) {
            Certificate cert=trust.getCertificate(aliases.nextElement());
            if (cert!=null) pem.append("-----BEGIN CERTIFICATE-----\n").append(Base64.getMimeEncoder(64,new byte[]{'\n'}).encodeToString(cert.getEncoded())).append("\n-----END CERTIFICATE-----\n");
        }
        Files.writeString(backup.resolve("trusted-roots.pem"),pem.toString());
    }

    static void backup() throws Exception {
        stage="read-only backup preflight";
        backup=ROOT.resolve(".local-backups/neon-delivery-"+DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now()));
        Files.createDirectory(backup); roots(); manifest=new Properties();
        try(Connection c=shared(true)) {
            preflight(c,false);
            manifest.setProperty("targetIdentity",identity()); manifest.setProperty("migrationHash",migrationHash());
            manifest.setProperty("parcelHash",dataHash(c)); manifest.setProperty("parcelCount",scalar(c,"SELECT count(*)::text FROM public.parcels"));
            manifest.setProperty("sequence",scalar(c,"SELECT pg_get_serial_sequence('public.parcels','id')"));
            String snapshot=scalar(c,"SELECT pg_export_snapshot()");
            stage="read-only pg_dump";
            int exit=command(List.of(PG.resolve("pg_dump.exe").toString(),"--format=custom","--no-owner","--no-acl","--no-password","--snapshot="+snapshot,"--file="+backup.resolve("before.dump")),pgEnvironment(false,secrets.get("db.name")),"dump.log");
            if(exit!=0) throw new IllegalStateException();
            c.rollback();
        }
        manifest.setProperty("archiveHash",hash(Files.readAllBytes(backup.resolve("before.dump"))));
        manifest.setProperty("backupTimeUtc",Instant.now().toString()); save();
        Files.writeString(POINTER,backup.toString());
        System.out.println("Protected logical backup saved. Parcel count="+manifest.getProperty("parcelCount")+". Shared database remains unchanged. Restore rehearsal is still required.");
    }

    static Flyway flyway(String jdbcUrl, Properties props, boolean protect) {
        Map<String,String> jdbc = new HashMap<>();
        for(String key : props.stringPropertyNames()) jdbc.put(key,props.getProperty(key));
        var configured=Flyway.configure().dataSource(jdbcUrl,props.getProperty("user"),props.getProperty("password"))
            .jdbcProperties(jdbc).locations("filesystem:"+ROOT.resolve("src/main/resources/db/migration").toString().replace('\\','/'))
            .schemas("public").defaultSchema("public").createSchemas(false).baselineOnMigrate(false).baselineVersion("1")
            .cleanDisabled(true).group(true).target("4").validateMigrationNaming(true)
            .initSql("SET lock_timeout='5s'; SET statement_timeout='60s'; SET idle_in_transaction_session_timeout='90s'; SET timezone='UTC'; SET datestyle='ISO, YMD'");
        if(protect) configured.callbacks(new Callback() {
            public boolean supports(Event event, Context context) { return event==Event.BEFORE_EACH_MIGRATE || event==Event.AFTER_EACH_MIGRATE; }
            public boolean canHandleInTransaction(Event event, Context context) { return true; }
            public String getCallbackName(){return "verify preserved parcels";}
            public void handle(Event event, Context context) {
                try {
                    if(event==Event.BEFORE_EACH_MIGRATE && "2".equals(context.getMigrationInfo().getVersion().toString())) {
                        try(Statement s=context.getConnection().createStatement()) {s.execute("LOCK TABLE public.parcels IN ACCESS EXCLUSIVE MODE");}
                        preflight(context.getConnection(),true); assertData(context.getConnection());
                    }
                    if(event==Event.AFTER_EACH_MIGRATE) assertData(context.getConnection());
                } catch(Exception failure) {throw new IllegalStateException("Preservation guard stopped migration");}
            }
        });
        return configured.load();
    }

    static void rehearse() throws Exception {
        load();stage="isolated restore ownership checks";
        Path cluster=ROOT.resolve("target/delivery-postgres");
        if(!Files.isRegularFile(cluster.resolve(".swiftdrop-test-cluster"))) throw new IllegalStateException();
        if(command(List.of(PG.resolve("pg_ctl.exe").toString(),"-D",cluster.toString(),"status"),Map.of(),"cluster-status.log")==0) throw new IllegalStateException();
        boolean started=false;
        String database="swiftdrop_neon_rehearsal_"+System.currentTimeMillis();
        try {
            if(command(List.of(PG.resolve("pg_ctl.exe").toString(),"-D",cluster.toString(),"-l",backup.resolve("local-postgres.log").toString(),"-o","-p 55439 -h 127.0.0.1","-w","start"),Map.of(),"cluster-start.log")!=0) throw new IllegalStateException();
            started=true;
            if(command(List.of(PG.resolve("createdb.exe").toString(),"--no-password",database),pgEnvironment(true,"postgres"),"createdb.log")!=0) throw new IllegalStateException();
            stage="restore recovery archive to isolated PostgreSQL";
            if(command(List.of(PG.resolve("pg_restore.exe").toString(),"--no-owner","--no-acl","--exit-on-error","--no-password","--dbname="+database,backup.resolve("before.dump").toString()),pgEnvironment(true,database),"restore.log")!=0) throw new IllegalStateException();
            Properties props=new Properties();props.setProperty("user",LOCAL_USER);props.setProperty("password","");
            try(Connection c=DriverManager.getConnection(LOCAL_ROOT+database,props)) {preflight(c,false);assertData(c);}
            stage="rehearse explicit baseline and grouped V2-V4";
            Flyway migration=flyway(LOCAL_ROOT+database,props,true);
            migration.baseline();
            if(migration.migrate().migrationsExecuted!=3) throw new IllegalStateException();
            migration.validate();
            try(Connection c=DriverManager.getConnection(LOCAL_ROOT+database,props)) {verifySchema(c);}
            if(migration.migrate().migrationsExecuted!=0) throw new IllegalStateException();
            manifest.setProperty("rehearsed","true");manifest.setProperty("rehearsalDatabase",database);manifest.setProperty("rehearsalTimeUtc",Instant.now().toString());save();
            System.out.println("Archive restore and exact migration rehearsal passed. Original parcel data and identity attachment match. Repeated migrate applies zero changes. Shared database remains unchanged.");
        } finally {
            if(started && command(List.of(PG.resolve("pg_ctl.exe").toString(),"-D",cluster.toString(),"-m","fast","-w","stop"),Map.of(),"cluster-stop.log")!=0) throw new IllegalStateException();
        }
    }
    static void verifySchema(Connection c) throws Exception {
        assertData(c);
        if(!"1,2,3,4".equals(scalar(c,"SELECT string_agg(version,',' ORDER BY installed_rank) FROM public.flyway_schema_history WHERE success"))) throw new IllegalStateException();
        if(!"3".equals(scalar(c,"SELECT count(*)::text FROM information_schema.columns WHERE table_schema='public' AND table_name='parcels' AND column_name IN ('sender_name','receiver_name','receiver_address') AND data_type='text'"))) throw new IllegalStateException();
        for(String table:List.of("delivery_quotes","parcel_confirmations","delivery_outbox")) {
            if(!"0".equals(scalar(c,"SELECT count(*)::text FROM public."+table))) throw new IllegalStateException();
        }
        if(!"3".equals(scalar(c,"SELECT count(*)::text FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND NOT t.tgisinternal AND t.tgname IN ('delivery_quotes_immutable','parcel_confirmations_immutable','parcels_cancellation_guard')"))) throw new IllegalStateException();
        if(!scalar(c,"SELECT pg_get_functiondef('public.guard_delivery_cancellation()'::regprocedure)").contains("IF NOT EXISTS")) throw new IllegalStateException();
    }
    static void apply() throws Exception {
        load();stage="verified recovery and live preservation preflight";
        if(!"true".equals(manifest.getProperty("rehearsed"))) throw new IllegalStateException();
        if(Duration.between(Instant.parse(manifest.getProperty("backupTimeUtc")),Instant.now()).compareTo(Duration.ofHours(2))>0) throw new IllegalStateException();
        try(Connection c=shared(true)){preflight(c,false);assertData(c);c.rollback();}
        stage="explicit shared baseline at 1";
        Flyway migration=flyway(url(),connectionProperties(),true);
        migration.baseline();
        manifest.setProperty("baselineTimeUtc",Instant.now().toString());save();
        stage="shared grouped V2-V4 migration";
        if(migration.migrate().migrationsExecuted!=3) throw new IllegalStateException();
        migration.validate();
        stage="shared post-migration verification";
        try(Connection c=shared(true)){verifySchema(c);c.rollback();}
        manifest.setProperty("applied","true");manifest.setProperty("appliedTimeUtc",Instant.now().toString());save();
        System.out.println("Shared migration completed and Flyway validated versions 1-4. All original parcel values/count and identity attachment match the restored backup; new delivery tables are empty. No application test data was inserted.");
    }
    static void verify() throws Exception {
        load();stage="read-only post-migration verification";
        try(Connection c=shared(true)){verifySchema(c);c.rollback();}
        flyway(url(),connectionProperties(),false).validate();
        System.out.println("Read-only verification passed: original parcels preserved, Flyway valid at 4, scoped cancellation guard and empty delivery tables verified.");
    }
}
