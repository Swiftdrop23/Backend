package swiftdrop.backend.deliveryrequest;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import swiftdrop.backend.pricing.PricingRules;
import swiftdrop.backend.pricing.ZoneWeightRule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Adapts the admin V5 zone tariff table to customer delivery quotes.
 *
 * <p>The published policy is deliberately small and deterministic: an active pickup zone establishes
 * coverage, the active destination zone's size rule supplies {@code baseFee + feePerKg * weight}, and
 * size is selected by weight: Small [0,2), Medium [2,10), Large [10,30) kg. An address must contain
 * exactly one configured area as a comma/newline-delimited component; ambiguous and uncovered addresses
 * are unsupported rather than guessed. Every database read produces one revision fingerprint retained by
 * an issued quote, so configuration edits require re-acceptance.</p>
 */
public final class JdbcDeliveryPricingConfigurationProvider implements DeliveryPricingConfigurationProvider {
    private static final List<Band> BANDS = List.of(
            new Band("Small", BigDecimal.ZERO, new BigDecimal("2")),
            new Band("Medium", new BigDecimal("2"), new BigDecimal("10")),
            new Band("Large", new BigDecimal("10"), new BigDecimal("30")));

    private final JdbcTemplate jdbc;

    public JdbcDeliveryPricingConfigurationProvider(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Snapshot> current() {
        try {
            List<Row> rows = jdbc.query("""
                    SELECT z.id AS zone_id, z.name AS zone_name, z.areas,
                           r.id AS rule_id, r.parcel_size, r.base_fee, r.fee_per_kg, r.currency
                    FROM delivery_zones z
                    LEFT JOIN delivery_pricing_rules r ON r.zone_id=z.id
                    WHERE z.active
                    ORDER BY z.id, r.parcel_size
                    """, (rs, index) -> row(rs));
            return snapshot(rows);
        } catch (DataAccessException unavailableOrPreV5Database) {
            // V5 may not yet be installed on a server. Keep the public quote API safely unavailable.
            return Optional.empty();
        }
    }

    static Optional<Snapshot> snapshot(List<Row> rows) {
        if (rows.isEmpty()) return Optional.empty();
        Map<Long, Zone> zones = new LinkedHashMap<>();
        List<Tariff> tariffs = new ArrayList<>();
        for (Row row : rows) {
            zones.putIfAbsent(row.zoneId(), new Zone(row.zoneId(), row.zoneName(), row.areas()));
            if (row.ruleId() != null) tariffs.add(new Tariff(row.ruleId(), row.zoneId(), row.size(), row.baseFee(),
                    row.perKg(), row.currency()));
        }
        if (tariffs.isEmpty()) return Optional.empty();
        Currency currency;
        try {
            currency = Currency.getInstance(tariffs.getFirst().currency());
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
        if (tariffs.stream().anyMatch(tariff -> !currency.getCurrencyCode().equals(tariff.currency()))) {
            return Optional.empty();
        }

        List<ZoneWeightRule> rules = new ArrayList<>();
        for (Zone pickup : zones.values()) {
            for (Zone destination : zones.values()) {
                for (Band band : BANDS) {
                    Tariff tariff = tariffs.stream().filter(candidate -> candidate.zoneId() == destination.id()
                            && candidate.size().equals(band.size())).findFirst().orElse(null);
                    if (tariff != null) rules.add(new ZoneWeightRule(zoneKey(pickup.id()), zoneKey(destination.id()),
                            band.minimum(), band.maximum(), tariff.baseFee(), tariff.perKg()));
                }
            }
        }
        if (rules.isEmpty()) return Optional.empty();
        return Optional.of(new Snapshot("admin-v5-" + fingerprint(zones.values(), tariffs), new AreaResolver(zones.values()),
                new PricingRules(currency, 2, RoundingMode.HALF_UP, rules)));
    }

    private static Row row(ResultSet rs) throws SQLException {
        Array value = rs.getArray("areas");
        String[] areas = value == null ? new String[0] : (String[]) value.getArray();
        Long ruleId = rs.getObject("rule_id", Long.class);
        return new Row(rs.getLong("zone_id"), rs.getString("zone_name"), List.of(areas), ruleId,
                rs.getString("parcel_size"), rs.getBigDecimal("base_fee"), rs.getBigDecimal("fee_per_kg"),
                rs.getString("currency"));
    }

    private static String zoneKey(long id) { return "admin-zone-" + id; }

    private static String fingerprint(Iterable<Zone> zones, List<Tariff> tariffs) {
        StringBuilder content = new StringBuilder();
        zones.forEach(zone -> content.append(zone.id()).append('|').append(zone.name()).append('|')
                .append(String.join(",", zone.areas())).append('\n'));
        tariffs.stream().sorted(Comparator.comparingLong(Tariff::id)).forEach(tariff -> content.append(tariff.id())
                .append('|').append(tariff.zoneId()).append('|').append(tariff.size()).append('|')
                .append(tariff.baseFee()).append('|').append(tariff.perKg()).append('|').append(tariff.currency()).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte value : digest) hex.append(String.format("%02x", value));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", impossible);
        }
    }

    static record Row(long zoneId, String zoneName, List<String> areas, Long ruleId, String size,
                      BigDecimal baseFee, BigDecimal perKg, String currency) {}
    private record Zone(long id, String name, List<String> areas) {}
    private record Tariff(long id, long zoneId, String size, BigDecimal baseFee, BigDecimal perKg, String currency) {}
    private record Band(String size, BigDecimal minimum, BigDecimal maximum) {}

    private static final class AreaResolver implements LocationZoneResolver {
        private final List<Zone> zones;
        private AreaResolver(Iterable<Zone> zones) {
            this.zones = new ArrayList<>();
            zones.forEach(this.zones::add);
        }
        @Override public ZoneResolution resolve(String pickup, String dropoff) {
            Zone pickupZone = singleMatch(pickup);
            if (pickupZone == null) return new ZoneResolution.Unsupported(ZoneResolution.Location.PICKUP);
            Zone dropoffZone = singleMatch(dropoff);
            if (dropoffZone == null) return new ZoneResolution.Unsupported(ZoneResolution.Location.DROP_OFF);
            return new ZoneResolution.Resolved(zoneKey(pickupZone.id()), zoneKey(dropoffZone.id()));
        }
        private Zone singleMatch(String address) {
            if (address == null) return null;
            List<String> components = java.util.Arrays.stream(address.toLowerCase(Locale.ROOT).split("[,\\r\\n]+"))
                    .map(String::trim)
                    .filter(component -> !component.isEmpty())
                    .toList();
            Zone matched = null;
            for (Zone zone : zones) {
                boolean covers = zone.areas().stream().map(area -> area.toLowerCase(Locale.ROOT).trim())
                        .anyMatch(components::contains);
                if (covers) {
                    if (matched != null) return null;
                    matched = zone;
                }
            }
            return matched;
        }
    }
}
