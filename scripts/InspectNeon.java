import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Standalone read-only JDBC inspection. Never loads Spring or local.properties. */
class InspectNeon {
    public static void main(String[] args) {
        try {
            inspect();
        } catch (SQLException failure) {
            // JDBC exception text can contain hosts, users, or connection strings.
            System.err.println("Inspection failed; SQLSTATE=" + failure.getSQLState()
                    + ". Connection details and exception text withheld. No migration was run.");
            System.exit(1);
        } catch (Exception failure) {
            System.err.println("Inspection could not run. Check the ignored credential file, JDBC driver, and script. Details withheld.");
            System.exit(1);
        }
    }

    static void inspect() throws Exception {
        Map<String, String> local = new HashMap<>();
        for (String line : Files.readAllLines(Path.of("local.neon.properties"), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            int separator = line.indexOf('=');
            if (separator < 1) throw new IllegalArgumentException();
            // Values are literal, including password backslashes and equals signs.
            local.put(line.substring(0, separator).trim(), line.substring(separator + 1));
        }
        for (String key : List.of("db.host", "db.name", "db.user", "db.password")) {
            if (!local.containsKey(key) || local.get(key).isBlank() || local.get(key).contains("<")) {
                System.out.println("Shared inspection credentials are not filled in yet. No connection attempted.");
                return;
            }
        }
        String host = local.get("db.host").trim();
        String database = local.get("db.name").trim();
        if (!host.matches("[a-zA-Z0-9.-]+\\.neon\\.tech") || !database.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException();
        }
        Properties properties = new Properties();
        properties.setProperty("user", local.get("db.user").trim());
        properties.setProperty("password", local.get("db.password"));
        properties.setProperty("sslmode", "verify-full");
        properties.setProperty("sslfactory", "org.postgresql.ssl.DefaultJavaSSLFactory");
        properties.setProperty("connectTimeout", "15");
        properties.setProperty("socketTimeout", "25");
        properties.setProperty("ApplicationName", "swiftdrop-read-only-inspection");
        // Transaction pooling may reject startup options. JDBC explicitly begins
        // every transaction READ ONLY instead of relying on pooled session state.
        properties.setProperty("readOnlyMode", "transaction");
        StringBuilder report = new StringBuilder("Read-only shared database inspection\n");
        try (Connection connection = DriverManager.getConnection("jdbc:postgresql://" + host + ":5432/" + database, properties)) {
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement guard = connection.createStatement(); ResultSet state = guard.executeQuery("SHOW transaction_read_only")) {
                if (!state.next() || !state.getString(1).equals("on")) throw new IllegalStateException();
            }
            try (Statement statement = connection.createStatement()) {
                String script = Files.readString(Path.of("scripts/inspect-shared-database.sql"))
                        .replace("BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;", "");
                boolean result = statement.execute(script);
                int section = 0;
                while (true) {
                    if (result) {
                        report.append("\nResult ").append(++section).append('\n');
                        try (ResultSet rows = statement.getResultSet()) {
                            ResultSetMetaData metadata = rows.getMetaData();
                            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                                if (i > 1) report.append('\t');
                                report.append(metadata.getColumnLabel(i));
                            }
                            report.append('\n');
                            while (rows.next()) {
                                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                                    if (i > 1) report.append('\t');
                                    report.append(Objects.toString(rows.getString(i), "NULL").replace("\n", " ").replace("\r", " "));
                                }
                                report.append('\n');
                            }
                        }
                    } else if (statement.getUpdateCount() == -1) break;
                    result = statement.getMoreResults();
                }
                for (SQLWarning warning = statement.getWarnings(); warning != null; warning = warning.getNextWarning()) {
                    report.append("NOTICE: ").append(warning.getMessage()).append('\n');
                }
            } finally {
                // Also rollback on failure; the source SQL normally rolls back itself.
                try (Statement rollback = connection.createStatement()) { rollback.execute("ROLLBACK"); }
            }
        }
        String sanitized = report.toString();
        for (String key : List.of("db.password", "db.host", "db.user")) {
            sanitized = sanitized.replace(local.get(key), "[withheld]");
        }
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/neon-inspection.txt"), sanitized);
        System.out.println("Read-only inspection complete. Sanitized metadata report: target/neon-inspection.txt");
    }
}
