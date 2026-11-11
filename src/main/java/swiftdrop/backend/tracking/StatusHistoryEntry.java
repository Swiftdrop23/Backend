package swiftdrop.backend.tracking;

import java.time.Instant;

/** One row of status_history. Status values are plain strings so FAILED (owned by the courier module) fits too. */
public record StatusHistoryEntry(String oldStatus, String newStatus, String changedBy, String note, Instant changedAt) {}
