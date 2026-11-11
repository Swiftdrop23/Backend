package swiftdrop.backend.deliveryrequest.persistence;

import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.dao.DataIntegrityViolationException;
import swiftdrop.backend.deliveryrequest.*;
import java.time.Clock;
import java.util.Optional;
import java.util.function.Function;

/** Quote row lock + global UNIQUE quote link + parcel/result/outbox writes in one transaction. */
public final class JdbcConfirmedDeliveryStore implements ConfirmedDeliveryStore {
    private final JdbcDeliveryRepository repository;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public JdbcConfirmedDeliveryStore(JdbcDeliveryRepository repository, TransactionTemplate transaction, Clock clock) {
        this.repository = repository;
        this.transaction = transaction;
        this.clock = clock;
    }

    @Override
    public DeliveryCreationResult confirmAtomically(CustomerIdentityProvider.Authenticated customer, String reference,
                                                    Function<State, DeliveryCreationResult> decision) {
        // This boundary must finish its own commit before returning a receipt. Joining an
        // outer transaction would also make a uniqueness retry reuse a failed transaction.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Confirmation must be invoked outside an existing transaction");
        }
        // Retry only a rolled-back unique conflict (tracking collision or competing confirmation).
        // Never retry an unknown commit outcome automatically.
        for (int attempt = 0; ; attempt++) {
            try {
                return transaction.execute(status -> confirmLocked(customer, reference, decision, status));
            } catch (DataIntegrityViolationException ex) {
                if (attempt >= 2 || !uniqueConflict(ex)) throw ex;
            }
        }
    }

    private boolean uniqueConflict(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState())) return true;
        }
        return false;
    }

    private DeliveryCreationResult confirmLocked(CustomerIdentityProvider.Authenticated customer, String reference,
                                                 Function<State, DeliveryCreationResult> decision,
                                                 org.springframework.transaction.TransactionStatus status) {
            var quote = repository.find(customer, reference, true);
            if (quote.isEmpty()) return decision.apply(new State(new IssuedQuoteLookupResult.NotFound(), Optional.empty()));
            var issued = quote.get();
            var completed = repository.completed(issued);
            if (completed.isEmpty() && !clock.instant().isBefore(issued.expiresAt())) {
                return new DeliveryCreationResult.Rejected(new QuoteConfirmationResult.Expired());
            }
            DeliveryCreationResult result = decision.apply(new State(new IssuedQuoteLookupResult.Found(issued.snapshot()), completed));
            if (result instanceof DeliveryCreationResult.Created created && completed.isEmpty()) {
                var timestamp = clock.instant();
                repository.record(created, timestamp);
                return new DeliveryCreationResult.Created(created.accepted(),
                        new swiftdrop.backend.parcel.ConfirmedParcelCreation.Receipt(created.parcel().parcelId(),
                                created.parcel().trackingNumber(), timestamp));
            }
            // Roll back any accidental writes from an unsuccessful participant.
            if (!(result instanceof DeliveryCreationResult.Created)) status.setRollbackOnly();
            return result;
    }
}
