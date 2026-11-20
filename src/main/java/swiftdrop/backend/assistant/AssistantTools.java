package swiftdrop.backend.assistant;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.Role;
import swiftdrop.backend.deliveryrequest.ConfiguredDeliveryPricing;
import swiftdrop.backend.pricing.QuoteRequest;
import swiftdrop.backend.pricing.QuoteResult;
import swiftdrop.backend.tracking.TrackingQueryService;
import swiftdrop.backend.tracking.TrackingStore;

import java.math.BigDecimal;
import java.sql.Array;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The tools Gemini may call. Every answer about prices, parcels or service areas comes from the
 * SwiftDrop services and database through these tools, never from the model's own guesses.
 * Tools only read data; the assistant cannot create, change or cancel deliveries.
 */
@Component
public class AssistantTools {

    static final String ESTIMATE = "estimate_delivery_fee";
    static final String TRACK = "track_parcel";
    static final String MY_DELIVERIES = "list_my_deliveries";
    static final String AREAS = "list_service_areas";

    private final ObjectProvider<ConfiguredDeliveryPricing> pricing;
    private final ObjectProvider<TrackingQueryService> tracking;
    private final JdbcTemplate jdbc;

    public AssistantTools(ObjectProvider<ConfiguredDeliveryPricing> pricing,
                          ObjectProvider<TrackingQueryService> tracking, JdbcTemplate jdbc) {
        this.pricing = pricing;
        this.tracking = tracking;
        this.jdbc = jdbc;
    }

    /** Function declarations sent to Gemini. Customers also get their own delivery list. */
    List<Map<String, Object>> declarations(AuthUser user) {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(function(ESTIMATE,
                "Get an indicative SwiftDrop delivery fee between two places for a parcel weight. "
                        + "Use the city or area names exactly as the user gave them.",
                Map.of("pickup", string("Pickup city or area, for example 'Colombo 03'"),
                        "dropoff", string("Drop-off city or area, for example 'Kadawatha'"),
                        "weightKg", number("Parcel weight in kilograms, for example 1.5")),
                List.of("pickup", "dropoff", "weightKg")));
        tools.add(function(TRACK,
                "Get the current status and timeline of a SwiftDrop parcel by its tracking number (for example SD-E693FAEC).",
                Map.of("trackingNumber", string("The parcel tracking number")),
                List.of("trackingNumber")));
        tools.add(function(AREAS,
                "Check whether SwiftDrop serves a place, or list all served zones and areas. "
                        + "Always call this before saying whether a place is served.",
                Map.of("place", string("Optional city or area to check, for example 'Moratuwa'")),
                List.of()));
        if (user.role() == Role.CUSTOMER) {
            tools.add(function(MY_DELIVERIES,
                    "List the signed-in customer's own recent deliveries with status and fee.",
                    Map.of("filter", Map.of("type", "STRING",
                            "description", "Which deliveries to list",
                            "enum", List.of("all", "in_progress", "delivered", "failed"))),
                    List.of()));
        }
        return tools;
    }

    /** Runs one tool call. Problems are returned as an "error" field so the model can explain them. */
    Map<String, Object> execute(String name, Map<String, Object> args, AuthUser user) {
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        try {
            return switch (name == null ? "" : name) {
                case ESTIMATE -> estimate(text(safeArgs.get("pickup")), text(safeArgs.get("dropoff")), safeArgs.get("weightKg"));
                case TRACK -> track(text(safeArgs.get("trackingNumber")), user);
                case AREAS -> areas(text(safeArgs.get("place")));
                case MY_DELIVERIES -> user.role() == Role.CUSTOMER
                        ? myDeliveries(user, text(safeArgs.get("filter")))
                        : error("Only customers have a delivery list.");
                default -> error("Unknown tool.");
            };
        } catch (IllegalArgumentException ex) {
            return error(ex.getMessage() == null ? "Invalid input." : ex.getMessage());
        } catch (RuntimeException ex) {
            return error("This information is not available right now.");
        }
    }

    Map<String, Object> estimate(String pickup, String dropoff, Object weightValue) {
        BigDecimal weight = decimal(weightValue);
        if (weight == null) return error("Ask the user for the parcel weight in kilograms.");
        ConfiguredDeliveryPricing service = pricing.getIfAvailable();
        if (service == null) return error("Pricing is not available right now.");
        QuoteResult result = service.estimate(new QuoteRequest(pickup, dropoff, weight));
        Map<String, Object> out = new LinkedHashMap<>();
        if (result instanceof QuoteResult.Priced priced) {
            out.put("supported", true);
            out.put("fee", priced.quotedAmount().toPlainString());
            out.put("currency", priced.currency().getCurrencyCode());
            out.put("note", "Indicative estimate. The final fee is confirmed on the Create Delivery page.");
        } else if (result instanceof QuoteResult.Unsupported) {
            out.put("supported", false);
            out.put("reason", "This route or weight is not served. Suggest list_service_areas to see covered areas. "
                    + "Parcels must weigh less than 30 kg.");
        } else {
            out.put("supported", false);
            out.put("reason", "Pricing is not configured right now.");
        }
        return out;
    }

    Map<String, Object> track(String trackingNumber, AuthUser user) {
        TrackingQueryService service = tracking.getIfAvailable();
        if (service == null) return error("Tracking is not available right now.");
        if (user.role() == Role.CUSTOMER) {
            Optional<TrackingQueryService.ParcelDetails> own = service.details(user.id(), trackingNumber);
            if (own.isPresent()) {
                TrackingQueryService.ParcelDetails d = own.get();
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("trackingNumber", d.trackingNumber());
                out.put("status", d.status());
                out.put("from", d.from());
                out.put("to", d.to());
                out.put("recipientName", d.recipientName());
                out.put("weightKg", d.weightKg());
                out.put("fee", d.feeAmount() == null ? null : d.feeAmount().toPlainString() + " " + d.feeCurrency());
                out.put("createdAt", colombo(d.createdAt()));
                out.put("timeline", d.timeline());
                return out;
            }
        }
        return service.trackPublic(trackingNumber)
                .<Map<String, Object>>map(p -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("trackingNumber", p.trackingNumber());
                    out.put("status", p.status());
                    out.put("timeline", p.timeline());
                    return out;
                })
                .orElseGet(() -> error("No parcel was found with that tracking number."));
    }

    Map<String, Object> myDeliveries(AuthUser user, String filterValue) {
        TrackingQueryService service = tracking.getIfAvailable();
        if (service == null) return error("Delivery history is not available right now.");
        TrackingStore.HistoryFilter filter = TrackingStore.HistoryFilter.parse(filterValue);
        TrackingQueryService.HistoryPage page = service.history(user.id(), filter, 0, 10);
        List<Map<String, Object>> items = new ArrayList<>();
        for (TrackingQueryService.HistoryItem item : page.items()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("trackingNumber", item.trackingNumber());
            row.put("status", item.status());
            row.put("from", item.from());
            row.put("to", item.to());
            row.put("fee", item.feeAmount() == null ? null : item.feeAmount().toPlainString() + " " + item.feeCurrency());
            row.put("createdAt", colombo(item.createdAt()));
            items.add(row);
        }
        return Map.of("deliveries", items, "count", items.size(), "moreAvailable", page.hasMore());
    }

    Map<String, Object> areas(String place) {
        List<Map<String, Object>> zones = jdbc.query(
                "SELECT name, areas FROM delivery_zones WHERE active ORDER BY name",
                (rs, row) -> {
                    Array array = rs.getArray("areas");
                    Object[] values = array == null ? new Object[0] : (Object[]) array.getArray();
                    List<String> names = new ArrayList<>();
                    for (Object value : values) names.add(String.valueOf(value));
                    Map<String, Object> zone = new LinkedHashMap<>();
                    zone.put("zone", rs.getString("name"));
                    zone.put("areas", names);
                    return zone;
                });
        Map<String, Object> out = new LinkedHashMap<>();
        if (place != null && !place.isBlank()) {
            String wanted = place.trim();
            String match = null;
            for (Map<String, Object> zone : zones) {
                for (Object area : (List<?>) zone.get("areas")) {
                    if (String.valueOf(area).equalsIgnoreCase(wanted)) match = String.valueOf(zone.get("zone"));
                }
            }
            out.put("place", wanted);
            out.put("served", match != null);
            if (match != null) out.put("zone", match);
            else out.put("note", "Not served. Only the exact areas listed below are served; do not assume nearby places are covered.");
        }
        out.put("zones", zones);
        return out;
    }

    private static Map<String, Object> function(String name, String description,
                                                Map<String, Object> properties, List<String> required) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "OBJECT");
        parameters.put("properties", properties);
        if (!required.isEmpty()) parameters.put("required", required);
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);
        if (!properties.isEmpty()) function.put("parameters", parameters);
        return function;
    }

    private static Map<String, Object> string(String description) {
        return Map.of("type", "STRING", "description", description);
    }

    private static Map<String, Object> number(String description) {
        return Map.of("type", "NUMBER", "description", description);
    }

    private static final java.time.format.DateTimeFormatter LOCAL_TIME =
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a 'Sri Lanka time'", java.util.Locale.ENGLISH)
                    .withZone(java.time.ZoneId.of("Asia/Colombo"));

    static String colombo(java.time.Instant value) {
        return value == null ? null : LOCAL_TIME.format(value);
    }

    static Map<String, Object> error(String message) {
        return Map.of("error", message);
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) return null;
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
