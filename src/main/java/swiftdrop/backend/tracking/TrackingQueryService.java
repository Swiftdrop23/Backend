package swiftdrop.backend.tracking;

import swiftdrop.backend.tracking.TrackingStore.HistoryFilter;
import swiftdrop.backend.tracking.TrackingStore.OwnedParcel;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

public class TrackingQueryService {
    /** Public view: status and timeline only. No names, addresses or phone numbers. */
    public record PublicTracking(String trackingNumber, String status, List<TrackingTimeline.Step> timeline) {}

    public record ParcelDetails(String trackingNumber, String status, Instant createdAt, String from, String to,
                                String recipientName, BigDecimal weightKg, BigDecimal feeAmount, String feeCurrency,
                                List<TrackingTimeline.Step> timeline, String courierName) {
        /** Older call sites (receipts, tests) that do not know about the courier. */
        public ParcelDetails(String trackingNumber, String status, Instant createdAt, String from, String to,
                             String recipientName, BigDecimal weightKg, BigDecimal feeAmount, String feeCurrency,
                             List<TrackingTimeline.Step> timeline) {
            this(trackingNumber, status, createdAt, from, to, recipientName, weightKg, feeAmount, feeCurrency,
                    timeline, null);
        }
    }

    public record HistoryItem(String trackingNumber, Instant createdAt, String from, String to, String status,
                              BigDecimal feeAmount, String feeCurrency) {}

    public record HistoryPage(List<HistoryItem> items, int page, int size, boolean hasMore) {}

    public static final int MAX_PAGE_SIZE = 50;
    private static final Pattern TRACKING_FORMAT = Pattern.compile("^[A-Za-z0-9-]{3,40}$");

    private final TrackingStore store;
    private final StatusHistoryService history;

    public TrackingQueryService(TrackingStore store, StatusHistoryService history) {
        this.store = store;
        this.history = history;
    }

    public Optional<PublicTracking> trackPublic(String trackingNumber) {
        if (!validTrackingNumber(trackingNumber)) return Optional.empty();
        return store.findByTrackingNumber(trackingNumber.trim().toUpperCase()).map(parcel -> new PublicTracking(
                parcel.trackingNumber(), TrackingTimeline.normalise(parcel.status()),
                withCreatedTime(TrackingTimeline.build(parcel.status(), history.findForParcel(parcel.id())),
                        parcel.createdAt())));
    }

    public Optional<ParcelDetails> details(String customerId, String trackingNumber) {
        if (!validTrackingNumber(trackingNumber)) return Optional.empty();
        return store.findOwned(customerId, trackingNumber.trim().toUpperCase()).map(parcel -> new ParcelDetails(
                parcel.trackingNumber(), TrackingTimeline.normalise(parcel.status()), parcel.createdAt(),
                parcel.pickupAddress(), parcel.dropoffAddress(), parcel.recipientName(), parcel.weightKg(),
                parcel.feeAmount(), parcel.feeCurrency(),
                withCreatedTime(TrackingTimeline.build(parcel.status(), history.findForParcel(parcel.id())),
                        parcel.createdAt()), parcel.courierName()));
    }

    public HistoryPage history(String customerId, HistoryFilter filter, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) throw new IllegalArgumentException("Invalid page");
        // Fetch one extra row to know whether another page exists.
        List<OwnedParcel> rows = store.listOwned(customerId, filter, size + 1, page * size);
        boolean hasMore = rows.size() > size;
        List<HistoryItem> items = rows.stream().limit(size).map(p -> new HistoryItem(p.trackingNumber(), p.createdAt(),
                p.pickupAddress(), p.dropoffAddress(), TrackingTimeline.normalise(p.status()), p.feeAmount(),
                p.feeCurrency())).toList();
        return new HistoryPage(items, page, size, hasMore);
    }

    /**
     * Parcels created by the customer flow may have no CREATED row in status_history, so the first step showed
     * "time not recorded". The booking time (confirmation) is when the parcel was created, so it fills that gap.
     * A recorded history time always wins.
     */
    static List<TrackingTimeline.Step> withCreatedTime(List<TrackingTimeline.Step> steps, Instant createdAt) {
        if (createdAt == null) return steps;
        return steps.stream().map(step -> "CREATED".equals(step.status()) && step.reached() && step.at() == null
                ? new TrackingTimeline.Step(step.status(), step.label(), step.reached(), step.current(), createdAt)
                : step).toList();
    }

    static boolean validTrackingNumber(String value) {
        return value != null && TRACKING_FORMAT.matcher(value.trim()).matches();
    }
}
