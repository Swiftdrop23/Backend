package swiftdrop.backend.parcel;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.beans.factory.annotation.Autowired;
import swiftdrop.backend.parcel.event.ParcelEventPublisher;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@Profile("!worker")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class ParcelService implements ConfirmedParcelCreation {

    private final ParcelRepository parcelRepository;
    private final ParcelEventPublisher eventPublisher;
    private final CustomerSenderProfile senderProfiles;

    @org.springframework.beans.factory.annotation.Value("${swiftdrop.delivery.persistence-enabled:false}")
    private boolean deliveryPersistenceEnabled;

    public ParcelService(ParcelRepository repository, ParcelEventPublisher publisher) {
        this(repository, publisher, customer -> java.util.Optional.empty());
    }

    /**
     * Called only inside the quote-locking transaction. Confirmation/outbox writes share it.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ConfirmedParcelCreation.Result createConfirmed(ConfirmedParcelCreation.Command command) {
        Objects.requireNonNull(command, "Confirmed parcel command is required");
        var sender = senderProfiles.senderName(command.customerId()).filter(name -> !name.isBlank());
        if (sender.isEmpty()) return new ConfirmedParcelCreation.Unavailable();
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Confirmed creation requires the quote confirmation transaction");
        }
        Parcel parcel = Parcel.builder().trackingNumber(nextTrackingNumber()).senderName(sender.get())
                .receiverName(command.creationDetails().recipientName()).receiverAddress(command.details().dropoffAddress())
                .status(ParcelStatus.CREATED).build();
        Parcel saved = parcelRepository.saveAndFlush(parcel);
        return new ConfirmedParcelCreation.Created(new ConfirmedParcelCreation.Receipt(saved.getId(), saved.getTrackingNumber()));
    }

    @Deprecated
    public Parcel create(Parcel parcel) {
        throw new UnsupportedOperationException("Direct parcel creation is disabled; confirm an owned issued quote");
    }

    /** Compatibility only while Member 2 writes are off. Never accepts server-owned fields. */
    @Transactional
    public Parcel createLegacy(String senderName, String receiverName, String receiverAddress) {
        if (deliveryPersistenceEnabled) {
            throw new UnsupportedOperationException("Legacy creation is disabled while quote confirmation is enabled");
        }
        if (senderName == null || senderName.isBlank() || receiverName == null || receiverName.isBlank()
                || receiverAddress == null || receiverAddress.isBlank()) {
            throw new IllegalArgumentException("Participant details are required");
        }
        Parcel saved = parcelRepository.saveAndFlush(Parcel.builder().trackingNumber(nextTrackingNumber())
                .senderName(senderName).receiverName(receiverName).receiverAddress(receiverAddress)
                .status(ParcelStatus.PENDING).build());
        // Retain the team's legacy event contract; Member 2 confirmations use their transactional outbox.
        eventPublisher.publishParcelCreated(new swiftdrop.backend.parcel.event.ParcelCreatedEvent(saved.getId(),
                saved.getTrackingNumber(), saved.getReceiverName(), saved.getReceiverAddress()));
        return saved;
    }

    public List<Parcel> getAllLegacy() { return parcelRepository.findAllLegacy(); }
    public java.util.Optional<Parcel> trackLegacy(String tracking) { return parcelRepository.findLegacyTracking(tracking); }

    private String nextTrackingNumber() {
        return "SD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    public List<Parcel> getAllForCustomer(String customerId) {
        return parcelRepository.findAllOwned(customerId);
    }

    public java.util.Optional<Parcel> trackForCustomer(String customerId, String trackingNumber) {
        return parcelRepository.findOwnedTracking(customerId, trackingNumber);
    }

    public List<Parcel> getAll() {
        return parcelRepository.findAll();
    }

    public Parcel getByTrackingNumber(String trackingNumber) {
        return parcelRepository.findByTrackingNumber(trackingNumber)
                .orElseThrow(() -> new RuntimeException("Parcel not found: " + trackingNumber));
    }
}
