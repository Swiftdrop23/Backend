package swiftdrop.backend.merchant;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "merchant_orders")
public class MerchantOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "merchant_id", nullable = false)
    private Long merchantId;

    // Member 2 ge parcel eka hadapu passe link karanna (ippa null wenna puluwan)
    @Column(name = "parcel_id")
    private Long parcelId;

    // Merchant ge own order number eka (eyage system eke)
    @Column(name = "external_reference", length = 100)
    private String externalReference;

    @Column(nullable = false, length = 50)
    private String status = "CREATED";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }

    public Long getMerchantId() { return merchantId; }
    public void setMerchantId(Long merchantId) { this.merchantId = merchantId; }

    public Long getParcelId() { return parcelId; }
    public void setParcelId(Long parcelId) { this.parcelId = parcelId; }

    public String getExternalReference() { return externalReference; }
    public void setExternalReference(String externalReference) { this.externalReference = externalReference; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Instant getCreatedAt() { return createdAt; }
}