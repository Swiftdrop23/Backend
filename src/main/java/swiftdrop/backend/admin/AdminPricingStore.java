package swiftdrop.backend.admin;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

@Repository
public class AdminPricingStore {
    private final JdbcTemplate jdbc;

    public AdminPricingStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record ZoneRow(long id, String name, List<String> areas, boolean active) {}
    public record RuleRow(long id, long zoneId, String zoneName, String size, BigDecimal baseFee, BigDecimal perKg, String currency) {}
    public record ReportRow(LocalDate date, long total, long delivered, long failed, double successRate, String status) {}
    public record Summary(long total, long delivered, long failed, double successRate, List<ReportRow> daily) {}

    public List<ZoneRow> zones() {
        return jdbc.query("SELECT id,name,areas,active FROM delivery_zones ORDER BY lower(name),id", (rs, n) -> zone(rs));
    }

    public ZoneRow insertZone(String name, List<String> areas, boolean active) {
        return jdbc.query(connection -> {
                    PreparedStatement statement = connection.prepareStatement("""
                            INSERT INTO delivery_zones(name,areas,active) VALUES (?, ?::text[], ?)
                            RETURNING id,name,areas,active
                            """);
                    statement.setString(1, name);
                    statement.setArray(2, connection.createArrayOf("text", areas.toArray(String[]::new)));
                    statement.setBoolean(3, active);
                    return statement;
                }, (rs, n) -> zone(rs)).get(0);
    }

    public ZoneRow updateZone(long id, String name, List<String> areas, boolean active) {
        List<ZoneRow> rows = jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    UPDATE delivery_zones SET name=?,areas=?::text[],active=?,updated_at=now() WHERE id=?
                    RETURNING id,name,areas,active
                    """);
            statement.setString(1, name);
            statement.setArray(2, connection.createArrayOf("text", areas.toArray(String[]::new)));
            statement.setBoolean(3, active);
            statement.setLong(4, id);
            return statement;
        }, (rs, n) -> zone(rs));
        return rows.stream().findFirst().orElse(null);
    }

    public List<RuleRow> rules() {
        return jdbc.query("""
                SELECT r.id,r.zone_id,z.name AS zone_name,r.parcel_size,r.base_fee,r.fee_per_kg,r.currency
                FROM delivery_pricing_rules r JOIN delivery_zones z ON z.id=r.zone_id
                ORDER BY lower(z.name),r.parcel_size
                """, (rs, n) -> rule(rs));
    }

    public RuleRow insertRule(long zoneId, String size, BigDecimal baseFee, BigDecimal perKg) {
        List<RuleRow> rows = jdbc.query("""
                INSERT INTO delivery_pricing_rules(zone_id,parcel_size,base_fee,fee_per_kg)
                SELECT z.id,?,?,? FROM delivery_zones z WHERE z.id=? AND z.active
                RETURNING id,zone_id,(SELECT name FROM delivery_zones WHERE id=zone_id) AS zone_name,
                    parcel_size,base_fee,fee_per_kg,currency
                """, (rs, n) -> rule(rs), size, baseFee, perKg, zoneId);
        return rows.stream().findFirst().orElse(null);
    }

    public RuleRow updateRule(long id, long zoneId, String size, BigDecimal baseFee, BigDecimal perKg) {
        List<RuleRow> rows = jdbc.query("""
                UPDATE delivery_pricing_rules r SET zone_id=z.id,parcel_size=?,base_fee=?,fee_per_kg=?,updated_at=now()
                FROM delivery_zones z WHERE r.id=? AND z.id=? AND z.active
                RETURNING r.id,r.zone_id,z.name AS zone_name,r.parcel_size,r.base_fee,r.fee_per_kg,r.currency
                """, (rs, n) -> rule(rs), size, baseFee, perKg, id, zoneId);
        return rows.stream().findFirst().orElse(null);
    }

    public List<ReportRow> report(LocalDate from, LocalDate to, String status) {
        return jdbc.query("""
                SELECT created_at::date AS report_date, count(*) AS total,
                    count(*) FILTER (WHERE status='DELIVERED') AS delivered,
                    count(*) FILTER (WHERE status='CANCELLED') AS failed
                FROM parcels
                WHERE created_at IS NOT NULL AND created_at >= ? AND created_at < (? + INTERVAL '1 day')
                    AND (?='All' OR (?='Delivered' AND status='DELIVERED') OR (?='Failed' AND status='CANCELLED'))
                GROUP BY created_at::date ORDER BY created_at::date
                """, (rs, n) -> report(rs), java.sql.Date.valueOf(from), java.sql.Date.valueOf(to), status, status, status);
    }

    public Summary summary() {
        List<ReportRow> daily = report(LocalDate.now().minusDays(6), LocalDate.now(), "All");
        long total = daily.stream().mapToLong(ReportRow::total).sum();
        long delivered = daily.stream().mapToLong(ReportRow::delivered).sum();
        long failed = daily.stream().mapToLong(ReportRow::failed).sum();
        return new Summary(total, delivered, failed, total == 0 ? 0 : Math.round(delivered * 10000.0 / total) / 100.0, daily);
    }

    private ZoneRow zone(ResultSet rs) throws SQLException {
        Array value = rs.getArray("areas");
        String[] items = value == null ? new String[0] : (String[]) value.getArray();
        return new ZoneRow(rs.getLong("id"), rs.getString("name"), Arrays.asList(items), rs.getBoolean("active"));
    }

    private RuleRow rule(ResultSet rs) throws SQLException {
        return new RuleRow(rs.getLong("id"), rs.getLong("zone_id"), rs.getString("zone_name"),
                rs.getString("parcel_size"), rs.getBigDecimal("base_fee"), rs.getBigDecimal("fee_per_kg"), rs.getString("currency"));
    }

    private ReportRow report(ResultSet rs) throws SQLException {
        long total = rs.getLong("total"); long delivered = rs.getLong("delivered"); long failed = rs.getLong("failed");
        double rate = total == 0 ? 0 : Math.round(delivered * 10000.0 / total) / 100.0;
        return new ReportRow(rs.getDate("report_date").toLocalDate(), total, delivered, failed, rate,
                failed > 0 ? "Failed" : "Delivered");
    }
}
