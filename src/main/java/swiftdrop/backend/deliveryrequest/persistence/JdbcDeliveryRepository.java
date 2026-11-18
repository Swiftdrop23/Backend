package swiftdrop.backend.deliveryrequest.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import swiftdrop.backend.deliveryrequest.*;
import swiftdrop.backend.notification.CustomerNotificationWriter;
import swiftdrop.backend.parcel.ConfirmedParcelCreation;
import swiftdrop.backend.parcel.ParcelStatus;
import swiftdrop.backend.pricing.QuoteResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

/** Explicit SQL keeps the additive quote/confirmation schema separate from legacy Parcel JSON. */
public final class JdbcDeliveryRepository implements IssuedQuoteLookup {
    private final JdbcTemplate jdbc;
    private final CustomerNotificationWriter notifications;

    public JdbcDeliveryRepository(JdbcTemplate jdbc, CustomerNotificationWriter notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    public record StoredQuote(IssuedQuoteSnapshot snapshot, String revision, Instant issuedAt, Instant expiresAt) {}

    public StoredQuote insert(CustomerIdentityProvider.Authenticated customer, DeliveryQuoteRequest details,
                              ConfiguredDeliveryPricing.Calculation calculation, Instant issued, Instant expires) {
        var price = ((DeliveryQuoteResult.Quoted) calculation.result()).price();
        UUID id = UUID.randomUUID();
        var dimensions = details.parcel().dimensionsCm();
        jdbc.update("""
            INSERT INTO delivery_quotes (id,customer_id,pickup_address,dropoff_address,weight_kg,
                length_cm,width_cm,height_cm,pickup_zone_id,dropoff_zone_id,configuration_revision,
                fee_amount,fee_currency,issued_at,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """, id, customer.customerId(), details.pickupAddress(), details.dropoffAddress(), details.parcel().weightKg(),
                dimensions.length(), dimensions.width(), dimensions.height(), calculation.zones().pickupZone(),
                calculation.zones().dropOffZone(), calculation.revision(), price.quotedAmount(), price.currency().getCurrencyCode(),
                Timestamp.from(issued), Timestamp.from(expires));
        return new StoredQuote(new IssuedQuoteSnapshot(id.toString(), customer.customerId(), details, price),
                calculation.revision(), issued, expires);
    }

    public Optional<StoredQuote> find(CustomerIdentityProvider.Authenticated customer, String reference, boolean lock) {
        UUID id;
        try { id = UUID.fromString(reference); }
        catch (IllegalArgumentException | NullPointerException ex) { return Optional.empty(); }
        return jdbc.query("SELECT * FROM delivery_quotes WHERE id=? AND customer_id=?" + (lock ? " FOR UPDATE" : ""),
                (rs, row) -> readQuote(rs), id, customer.customerId()).stream().findFirst();
    }

    @Override
    public IssuedQuoteLookupResult findForConfirmation(CustomerIdentityProvider.Authenticated customer, String reference) {
        return find(customer, reference, false).<IssuedQuoteLookupResult>map(q -> new IssuedQuoteLookupResult.Found(q.snapshot()))
                .orElseGet(IssuedQuoteLookupResult.NotFound::new);
    }

    public Optional<DeliveryCreationResult.Created> completed(StoredQuote quote) {
        return jdbc.query("""
            SELECT c.*,p.tracking_number FROM parcel_confirmations c JOIN parcels p ON p.id=c.parcel_id WHERE c.quote_id=?
            """, (rs, row) -> {
            var fee = new QuoteResult.Priced(rs.getBigDecimal("accepted_fee_amount"),
                    Currency.getInstance(rs.getString("accepted_fee_currency")));
            var recipient = new DeliveryCreationDetails(rs.getString("recipient_name"), rs.getString("recipient_phone"));
            var command = new ConfirmedParcelCreation.Command(quote.snapshot().quoteId(), quote.snapshot().ownerCustomerId(),
                    quote.snapshot().details(), fee, recipient);
            return new DeliveryCreationResult.Created(command, new ConfirmedParcelCreation.Receipt(rs.getLong("parcel_id"),
                    rs.getString("tracking_number"), rs.getTimestamp("confirmed_at").toInstant()));
        }, UUID.fromString(quote.snapshot().quoteId())).stream().findFirst();
    }

    public void record(DeliveryCreationResult.Created created, Instant confirmedAt) {
        var accepted = created.accepted();
        jdbc.update("""
            INSERT INTO parcel_confirmations (parcel_id,quote_id,accepted_fee_amount,accepted_fee_currency,
                recipient_name,recipient_phone,confirmed_at) VALUES (?,?,?,?,?,?,?)
            """, created.parcel().parcelId(), UUID.fromString(accepted.quoteId()), accepted.acceptedFee().quotedAmount(),
                accepted.acceptedFee().currency().getCurrencyCode(), accepted.creationDetails().recipientName(),
                accepted.creationDetails().recipientPhone(), Timestamp.from(confirmedAt));
        jdbc.update("""
            INSERT INTO delivery_outbox (id,parcel_id,tracking_number,receiver_name,receiver_address,created_at)
                VALUES (?,?,?,?,?,?)
            """, UUID.randomUUID(), created.parcel().parcelId(), created.parcel().trackingNumber(),
                accepted.creationDetails().recipientName(), accepted.details().dropoffAddress(), Timestamp.from(confirmedAt));
        notifications.record(accepted.customerId(), created.parcel().trackingNumber(), ParcelStatus.CREATED);
    }

    private StoredQuote readQuote(ResultSet rs) throws SQLException {
        var dimensions = new DeliveryQuoteRequest.DimensionsCm(rs.getBigDecimal("length_cm"),
                rs.getBigDecimal("width_cm"), rs.getBigDecimal("height_cm"));
        var details = new DeliveryQuoteRequest(rs.getString("pickup_address"), rs.getString("dropoff_address"),
                new DeliveryQuoteRequest.ParcelDetails(rs.getBigDecimal("weight_kg"), dimensions));
        var price = new QuoteResult.Priced(rs.getBigDecimal("fee_amount"), Currency.getInstance(rs.getString("fee_currency")));
        return new StoredQuote(new IssuedQuoteSnapshot(rs.getObject("id").toString(), rs.getString("customer_id"), details, price),
                rs.getString("configuration_revision"), rs.getTimestamp("issued_at").toInstant(), rs.getTimestamp("expires_at").toInstant());
    }
}
