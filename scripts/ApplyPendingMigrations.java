import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationInfoService;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.output.ValidateOutput;
import org.flywaydb.core.api.output.ValidateResult;

/**
 * Explicit operator tool for the shared Neon database. Never called by API startup or tests.
 *
 *   info                         read-only: lists every migration and its state, then validates checksums
 *   migrate <current> <target>   applies pending migrations up to <target>, only if the database is at <current>
 *
 * Credentials are read from local.neon.properties, local.properties or .env (all Git-ignored).
 * No clean, repair, baseline or out-of-order migration is ever performed.
 */
class ApplyPendingMigrations {
    static final Path ROOT = Path.of("").toAbsolutePath().normalize();
    static String secret = null;

    public static void main(String[] args) {
        java.util.logging.LogManager.getLogManager().reset();
        try {
            Map<String, String> db = credentials();
            if (args.length == 1 && args[0].equals("info")) {
                info(db);
            } else if (args.length == 3 && args[0].equals("migrate")) {
                migrate(db, args[1], args[2]);
            } else {
                System.err.println("Usage: info | migrate <expectedCurrentVersion> <targetVersion>");
                System.exit(2);
            }
        } catch (Exception failure) {
            System.err.println();
            System.err.println("STOPPED: " + safe(failure));
            System.exit(1);
        }
    }

    // ---------------------------------------------------------------- credentials

    static Map<String, String> credentials() throws Exception {
        Map<String, String> p = new HashMap<>();
        List<String> found = new ArrayList<>();
        for (String fileName : List.of("local.neon.properties", "local.properties", ".env")) {
            Path file = ROOT.resolve(fileName);
            if (!Files.isRegularFile(file)) continue;
            found.add(fileName);
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String t = line.replace("﻿", "").strip();   // ignore a UTF-8 byte-order mark
                if (t.isEmpty() || t.startsWith("#")) continue;
                if (t.startsWith("export ")) t = t.substring(7).strip();
                int split = t.indexOf('=');
                if (split <= 0) continue;
                String key = t.substring(0, split).trim();
                String value = t.substring(split + 1).trim();
                if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1);
                }
                p.putIfAbsent(key, value);
            }
        }
        if (found.isEmpty()) {
            throw new IllegalStateException("No local.neon.properties, local.properties or .env file found in " + ROOT);
        }

        String host, name, user, pass;
        if (p.containsKey("db.host")) {
            host = p.get("db.host");
            name = p.get("db.name");
            user = p.get("db.user");
            pass = p.get("db.password");
        } else {
            String url = first(p, "spring.datasource.url", "SPRING_DATASOURCE_URL", "DB_URL", "DATABASE_URL", "NEON_DATABASE_URL");
            user = first(p, "spring.datasource.username", "SPRING_DATASOURCE_USERNAME", "DB_USERNAME", "DB_USER");
            pass = first(p, "spring.datasource.password", "SPRING_DATASOURCE_PASSWORD", "DB_PASSWORD");
            if (url == null) {
                throw new IllegalStateException("No database URL key found in " + found
                        + " (looked for db.host, spring.datasource.url, SPRING_DATASOURCE_URL, DB_URL, DATABASE_URL)");
            }
            Matcher m = Pattern.compile("^(?:jdbc:)?postgres(?:ql)?://(?:([^:@/]+)(?::([^@/]*))?@)?([^/:?]+)(?::\\d+)?/([^?]+)")
                    .matcher(url.trim());
            if (!m.find()) throw new IllegalStateException("Database URL format not recognised");
            host = m.group(3);
            name = m.group(4);
            if (user == null && m.group(1) != null) user = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
            if (pass == null && m.group(2) != null) pass = URLDecoder.decode(m.group(2), StandardCharsets.UTF_8);
        }

        for (String[] entry : new String[][] {{"host", host}, {"database name", name}, {"user", user}, {"password", pass}}) {
            if (entry[1] == null || entry[1].isBlank() || entry[1].contains("${") || entry[1].contains("<")) {
                throw new IllegalStateException("Database " + entry[0] + " is missing or is a placeholder in " + found);
            }
        }
        host = host.trim().replace("-pooler.", ".");   // migrations must use the direct (non-pooled) endpoint
        if (!host.matches("[a-zA-Z0-9.-]+\\.neon\\.tech")) {
            throw new IllegalStateException("Refusing to run: database host is not a *.neon.tech host");
        }
        if (!name.matches("[a-zA-Z0-9_-]+")) throw new IllegalStateException("Unexpected database name");
        secret = pass;

        System.out.println("Target : " + host + " / " + name + "  (user " + user + ")");
        System.out.println("Config : read from " + found);
        System.out.println();
        return Map.of("host", host, "name", name, "user", user, "password", pass);
    }

    static String first(Map<String, String> p, String... keys) {
        for (String k : keys) if (p.get(k) != null && !p.get(k).isBlank()) return p.get(k);
        // fallback: any key ending in the same suffix, e.g. "app.datasource.url" for "spring.datasource.url"
        for (String k : keys) {
            int dot = k.indexOf('.');
            if (dot < 0) continue;
            String suffix = k.substring(dot).toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : p.entrySet()) {
                if (e.getKey().toLowerCase(Locale.ROOT).endsWith(suffix) && e.getValue() != null && !e.getValue().isBlank()) {
                    return e.getValue();
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- flyway

    static Flyway flyway(Map<String, String> db, String target, boolean ignorePending) {
        Map<String, String> jdbc = new HashMap<>();
        jdbc.put("sslmode", "verify-full");
        jdbc.put("sslfactory", "org.postgresql.ssl.DefaultJavaSSLFactory");
        jdbc.put("connectTimeout", "15");
        jdbc.put("socketTimeout", "120");
        jdbc.put("ApplicationName", "swiftdrop-pending-migration");

        var configuration = Flyway.configure()
                .dataSource("jdbc:postgresql://" + db.get("host") + ":5432/" + db.get("name"), db.get("user"), db.get("password"))
                .jdbcProperties(jdbc)
                .locations("filesystem:" + ROOT.resolve("src/main/resources/db/migration").toString().replace('\\', '/'))
                .schemas("public").defaultSchema("public").createSchemas(false)
                .baselineOnMigrate(false)
                .cleanDisabled(true)
                .outOfOrder(false)
                .group(true)                      // all pending migrations commit together or not at all
                .validateMigrationNaming(true)
                .validateOnMigrate(true)
                .initSql("SET lock_timeout='5s'; SET statement_timeout='60s'; SET timezone='UTC'");
        if (target != null) configuration.target(target);
        if (ignorePending) configuration.ignoreMigrationPatterns("*:pending");
        return configuration.load();
    }

    static void printTable(MigrationInfoService info) {
        System.out.printf("%-8s %-45s %s%n", "VERSION", "DESCRIPTION", "STATE");
        System.out.println("-".repeat(75));
        for (MigrationInfo i : info.all()) {
            String version = i.getVersion() == null ? "-" : i.getVersion().getVersion();
            System.out.printf("%-8s %-45s %s%n", version, i.getDescription(), i.getState());
        }
        System.out.println();
    }

    static boolean printValidation(Flyway flyway) {
        ValidateResult result = flyway.validateWithResult();
        if (result.validationSuccessful) {
            System.out.println("Validation : OK (applied migrations match the files in src/main/resources/db/migration)");
            return true;
        }
        System.out.println("Validation : FAILED");
        if (result.invalidMigrations != null) {
            for (ValidateOutput o : result.invalidMigrations) {
                String message = o.errorDetails == null ? "" : o.errorDetails.errorMessage;
                System.out.println("  V" + o.version + " " + o.description + " -> " + message);
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- modes

    static void info(Map<String, String> db) {
        Flyway flyway = flyway(db, null, true);
        MigrationInfoService info = flyway.info();
        printTable(info);
        MigrationInfo current = info.current();
        System.out.println("Current version : " + (current == null ? "none" : current.getVersion().getVersion()));
        System.out.println("Pending         : " + versions(info.pending()));
        printValidation(flyway);
        System.out.println();
        System.out.println("Read-only. Nothing was changed.");
    }

    static void migrate(Map<String, String> db, String expectedCurrent, String target) {
        Flyway check = flyway(db, null, true);
        MigrationInfoService info = check.info();
        printTable(info);

        MigrationInfo current = info.current();
        String currentVersion = current == null ? "none" : current.getVersion().getVersion();
        if (!currentVersion.equals(expectedCurrent)) {
            throw new IllegalStateException("Database is at version " + currentVersion + ", but you said " + expectedCurrent
                    + ". Someone may have changed it. Nothing was changed.");
        }
        for (MigrationInfo i : info.all()) {
            if (i.getState().isFailed()) {
                throw new IllegalStateException("Migration " + i.getVersion() + " is in FAILED state. Nothing was changed.");
            }
        }
        if (!printValidation(check)) {
            throw new IllegalStateException("Applied migrations do not match the files. Nothing was changed.");
        }

        MigrationVersion targetVersion = MigrationVersion.fromVersion(target);
        List<String> toApply = new ArrayList<>();
        for (MigrationInfo i : info.pending()) {
            if (i.getVersion() != null && i.getVersion().compareTo(targetVersion) <= 0) {
                toApply.add("V" + i.getVersion().getVersion() + " " + i.getDescription());
            }
        }
        if (toApply.isEmpty()) {
            throw new IllegalStateException("No pending migration up to version " + target + ". Nothing was changed.");
        }

        System.out.println();
        System.out.println("Applying : " + toApply);
        int executed = flyway(db, target, false).migrate().migrationsExecuted;
        System.out.println("Executed : " + executed + " migration(s)");
        System.out.println();

        Flyway after = flyway(db, null, true);
        MigrationInfoService afterInfo = after.info();
        printTable(afterInfo);
        System.out.println("Current version : " + afterInfo.current().getVersion().getVersion());
        printValidation(after);
        System.out.println();
        System.out.println("DONE.");
    }

    static String versions(MigrationInfo[] list) {
        List<String> out = new ArrayList<>();
        for (MigrationInfo i : list) out.add("V" + i.getVersion().getVersion() + " " + i.getDescription());
        return out.isEmpty() ? "none" : out.toString();
    }

    static String safe(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable c = failure; c != null; c = c.getCause()) {
            if (text.length() > 0) text.append(" <- ");
            text.append(c.getClass().getSimpleName()).append(": ").append(c.getMessage());
        }
        String out = text.toString();
        if (secret != null && !secret.isEmpty()) out = out.replace(secret, "****");
        return out;
    }
}