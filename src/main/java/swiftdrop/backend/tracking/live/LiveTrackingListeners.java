package swiftdrop.backend.tracking.live;

import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Pushes to open streams only after the status change is committed, so clients never see a rolled-back status. */
public class LiveTrackingListeners {
    private final LiveTrackingHub hub;

    public LiveTrackingListeners(LiveTrackingHub hub) { this.hub = hub; }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStatusChanged(ParcelStatusChanged event) {
        hub.publish(event.trackingNo());
    }
}
