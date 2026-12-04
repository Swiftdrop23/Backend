package swiftdrop.backend.courier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import java.io.*;
import java.time.*;
import java.util.*;
import static swiftdrop.backend.courier.CourierModels.*;

@Service
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class CourierService {
    private final CourierRepository repository;
    private final ApplicationEventPublisher events;
    private final PickupPaymentGuard payments;
    public CourierService(CourierRepository repository, ApplicationEventPublisher events) { this(repository, events, PickupPaymentGuard.NONE); }
    @Autowired
    public CourierService(CourierRepository repository, ApplicationEventPublisher events, PickupPaymentGuard payments) {
        this.repository = repository; this.events = events; this.payments = payments;
    }
    @Transactional(readOnly = true)
    public List<Delivery> list(String subject, LocalDate date) { return repository.list(subject, date); }
    @Transactional(readOnly = true)
    public Delivery get(String subject, long id) { return repository.get(subject, id, false); }

    @Transactional
    public Delivery update(String subject, long id, StatusUpdate update) {
        Delivery current = repository.get(subject, id, true);
        if (update.version() == null || current.version() != update.version()) throw new CourierException(HttpStatus.CONFLICT, "Delivery changed. Refresh before saving.");
        if (!current.status().canMoveTo(update.status())) throw CourierException.invalid("This status change is not allowed.");
        if (update.status() == CourierStatus.PICKED_UP) {
            payments.blockPickup(current.parcelId()).ifPresent(message -> { throw CourierException.invalid(message); });
        }
        if (update.status() == CourierStatus.DELIVERED) {
            payments.blockDelivery(current.parcelId()).ifPresent(message -> { throw CourierException.invalid(message); });
            if ((update.recipientName() == null || update.recipientName().isBlank()) && update.proofId() == null) throw CourierException.invalid("Add a recipient name or photo proof.");
            if (update.proofId() != null && !repository.ownsProof(id, update.proofId())) throw CourierException.invalid("Photo proof does not belong to this delivery.");
        } else if (update.proofId() != null) throw CourierException.invalid("Photo proof is only accepted for delivery completion.");
        if (update.status() == CourierStatus.FAILED) {
            if (!CourierStatus.FAILURE_REASONS.contains(Objects.toString(update.failureReason(), ""))) throw CourierException.invalid("Select a failure reason.");
            if ("Other".equals(update.failureReason()) && (update.note() == null || update.note().isBlank())) throw CourierException.invalid("Describe the failure reason in the note.");
        }
        Instant now = Instant.now();
        repository.save(current, update, now);
        events.publishEvent(new StatusChanged(id, current.parcelId(), current.trackingNumber(), current.status(), update.status(), subject, now));
        return repository.get(subject, id, false);
    }

    @Transactional
    public UUID upload(String subject, long id, MultipartFile file) {
        Delivery current = repository.get(subject, id, true);
        if (current.status() != CourierStatus.OUT_FOR_DELIVERY) throw CourierException.invalid("Photo proof can only be added when out for delivery.");
        if (file == null || file.isEmpty() || file.getSize() > 5 * 1024 * 1024) throw CourierException.invalid("Choose a JPEG or PNG up to 5 MB.");
        try {
            // Bound the read too; never trust client metadata or filename for type/storage.
            byte[] bytes;
            try (var stream = file.getInputStream()) { bytes = stream.readNBytes(5 * 1024 * 1024 + 1); }
            if (bytes.length > 5 * 1024 * 1024) throw CourierException.invalid("Photo is too large.");
            String type;
            if (bytes.length >= 8 && bytes[0] == (byte)0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47 && bytes[4] == 13 && bytes[5] == 10 && bytes[6] == 26 && bytes[7] == 10) type = "image/png";
            else if (bytes.length >= 3 && bytes[0] == (byte)0xff && bytes[1] == (byte)0xd8 && bytes[2] == (byte)0xff) type = "image/jpeg";
            else throw CourierException.invalid("Photo must be a JPEG or PNG image.");
            try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw CourierException.invalid("Photo could not be read.");
                var reader = readers.next();
                try {
                    reader.setInput(input);
                    if ((long) reader.getWidth(0) * reader.getHeight(0) > 20_000_000) throw CourierException.invalid("Photo exceeds 20 megapixels.");
                    if (reader.read(0) == null) throw CourierException.invalid("Photo could not be read.");
                } finally { reader.dispose(); }
            }
            UUID proofId = UUID.randomUUID();
            repository.addProof(id, new Proof(proofId, type, bytes));
            return proofId;
        } catch (IOException e) { throw CourierException.invalid("Photo could not be read."); }
    }

    @Transactional(readOnly = true)
    public Proof proof(String subject, long id, UUID proofId) {
        repository.get(subject, id, false);
        return repository.proof(id, proofId);
    }
}
