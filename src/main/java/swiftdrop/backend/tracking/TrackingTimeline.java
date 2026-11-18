package swiftdrop.backend.tracking;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Builds the 5-step timeline shown on the tracking, details and public pages. */
public final class TrackingTimeline {
    public record Step(String status, String label, boolean reached, boolean current, Instant at) {}

    static final List<String> MAIN_STEPS = List.of("CREATED", "PICKED_UP", "IN_TRANSIT", "OUT_FOR_DELIVERY", "DELIVERED");
    private static final List<String> LABELS = List.of("Created", "Picked Up", "In Transit", "Out for Delivery", "Delivered");

    private TrackingTimeline() {}

    public static List<Step> build(String currentStatus, List<StatusHistoryEntry> history) {
        String current = normalise(currentStatus);
        boolean terminal = current.equals("FAILED") || current.equals("CANCELLED");

        int reachedIndex;
        if (terminal) {
            // Last main step the parcel actually reached before it failed or was cancelled.
            reachedIndex = 0;
            for (StatusHistoryEntry entry : history) {
                reachedIndex = Math.max(reachedIndex, MAIN_STEPS.indexOf(normalise(entry.newStatus())));
            }
        } else {
            reachedIndex = Math.max(0, MAIN_STEPS.indexOf(current));
        }

        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < MAIN_STEPS.size(); i++) {
            String status = MAIN_STEPS.get(i);
            boolean reached = i <= reachedIndex;
            steps.add(new Step(status, LABELS.get(i), reached, !terminal && i == reachedIndex,
                    reached ? lastTimeOf(status, history) : null));
        }
        if (terminal) {
            steps.add(new Step(current, current.equals("FAILED") ? "Failed" : "Cancelled", true, true,
                    lastTimeOf(current, history)));
        }
        return steps;
    }

    /** Legacy rows use PENDING for a parcel that has only been created. */
    static String normalise(String status) {
        return status == null || status.equals("PENDING") ? "CREATED" : status;
    }

    private static Instant lastTimeOf(String status, List<StatusHistoryEntry> history) {
        Instant at = null;
        for (StatusHistoryEntry entry : history) {
            if (normalise(entry.newStatus()).equals(status)) at = entry.changedAt();
        }
        return at;
    }
}
