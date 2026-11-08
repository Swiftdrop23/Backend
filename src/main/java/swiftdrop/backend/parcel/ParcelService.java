package swiftdrop.backend.parcel;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import swiftdrop.backend.parcel.event.ParcelCreatedEvent;
import swiftdrop.backend.parcel.event.ParcelEventPublisher;

import java.util.List;
import java.util.UUID;

@Service
@Profile("!worker")
@RequiredArgsConstructor
public class ParcelService {

    private final ParcelRepository parcelRepository;
    private final ParcelEventPublisher eventPublisher;

    @Transactional
    public Parcel create(Parcel parcel) {
        parcel.setTrackingNumber("SD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        Parcel saved = parcelRepository.save(parcel);

        eventPublisher.publishParcelCreated(new ParcelCreatedEvent(
                saved.getId(),
                saved.getTrackingNumber(),
                saved.getReceiverName(),
                saved.getReceiverAddress()
        ));

        return saved;
    }

    public List<Parcel> getAll() {
        return parcelRepository.findAll();
    }

    public Parcel getByTrackingNumber(String trackingNumber) {
        return parcelRepository.findByTrackingNumber(trackingNumber)
                .orElseThrow(() -> new RuntimeException("Parcel not found: " + trackingNumber));
    }
}