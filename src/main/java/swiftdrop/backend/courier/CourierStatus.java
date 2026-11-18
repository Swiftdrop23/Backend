package swiftdrop.backend.courier;

import java.util.Set;

public enum CourierStatus {
    PENDING, PICKED_UP, IN_TRANSIT, OUT_FOR_DELIVERY, DELIVERED, FAILED;

    public boolean complete() { return this == DELIVERED || this == FAILED; }

    public boolean canMoveTo(CourierStatus next) {
        if (next == null) return false;
        return switch (this) {
            case PENDING -> next == PICKED_UP;
            case PICKED_UP -> next == IN_TRANSIT;
            case IN_TRANSIT -> next == OUT_FOR_DELIVERY;
            case OUT_FOR_DELIVERY -> next == DELIVERED || next == FAILED;
            default -> false;
        };
    }

    public static final Set<String> FAILURE_REASONS = Set.of(
            "Recipient not available", "Wrong address", "Refused by recipient", "Phone not answering", "Other");
}
