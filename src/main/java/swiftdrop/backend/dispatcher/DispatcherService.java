package swiftdrop.backend.dispatcher;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import swiftdrop.backend.dispatcher.DispatcherModels.*;
import swiftdrop.backend.parcel.Parcel;
import swiftdrop.backend.parcel.ParcelRepository;
import swiftdrop.backend.parcel.ParcelStatus;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DispatcherService {

    private static final int DEFAULT_COURIER_CAPACITY = 10;

    private final ParcelRepository parcelRepository;
    private final AssignmentRepository assignmentRepository;
    private final JdbcTemplate jdbcTemplate;

    public record CourierRow(Long id, String name) {}

    @Transactional(readOnly = true)
    public List<CourierRow> listCouriers() {
        try {
            return jdbcTemplate.query(
                    "SELECT id, user_subject FROM courier_profiles ORDER BY id ASC",
                    (rs, rowNum) -> new CourierRow(rs.getLong("id"), rs.getString("user_subject"))
            ).stream().map(this::withDisplayName).toList();
        } catch (Exception ex) {
            return List.of();
        }
    }

    /** Show the courier's real name when the profile belongs to a SwiftDrop user account (user_subject = users.id). */
    private CourierRow withDisplayName(CourierRow row) {
        String subject = row.name();
        if (subject == null || !subject.chars().allMatch(Character::isDigit) || subject.isEmpty()) {
            return row;
        }
        try {
            List<String> names = jdbcTemplate.queryForList(
                    "SELECT full_name FROM users WHERE id = ?", String.class, Long.parseLong(subject));
            if (names != null && !names.isEmpty() && names.getFirst() != null && !names.getFirst().isBlank()) {
                return new CourierRow(row.id(), names.getFirst());
            }
        } catch (RuntimeException ignored) {
            // Keep the subject when user details are unavailable.
        }
        return row;
    }

    @Transactional(readOnly = true)
    public List<UnassignedParcelDto> getUnassignedParcels() {
        Set<Long> assignedParcelIds = assignmentRepository.findByActiveTrue().stream()
                .map(a -> a.getParcel().getId())
                .collect(Collectors.toSet());

        return parcelRepository.findAll().stream()
                .filter(p -> isWaiting(p.getStatus()))
                .filter(p -> !assignedParcelIds.contains(p.getId()))
                .sorted(Comparator.comparing(Parcel::getId).reversed())
                .map(this::toUnassignedDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<CourierWorkloadDto> getCourierWorkloads() {
        List<CourierRow> couriers = listCouriers();
        List<Assignment> activeAssignments = assignmentRepository.findByActiveTrue();
        Map<Long, List<Assignment>> byCourier = activeAssignments.stream()
                .collect(Collectors.groupingBy(Assignment::getCourierId));

        return couriers.stream().map(c -> {
            List<Assignment> assigned = byCourier.getOrDefault(c.id(), List.of());
            int pickedUp = 0;
            int inTransit = 0;
            int outForDelivery = 0;
            int active = 0;

            for (Assignment a : assigned) {
                ParcelStatus st = a.getParcel().getStatus();
                if (isClosed(st)) {
                    continue;
                }
                active++;
                if (st == ParcelStatus.PICKED_UP) pickedUp++;
                else if (st == ParcelStatus.IN_TRANSIT) inTransit++;
                else if (st == ParcelStatus.OUT_FOR_DELIVERY) outForDelivery++;
            }

            int deliveredToday = countDeliveredToday(c.id(), assigned);
            int failedToday = countFailedToday(c.id());

            return new CourierWorkloadDto(
                    c.id(),
                    c.name(),
                    active,
                    DEFAULT_COURIER_CAPACITY,
                    pickedUp,
                    inTransit,
                    outForDelivery,
                    deliveredToday,
                    failedToday
            );
        }).toList();
    }

    @Transactional(readOnly = true)
    public CourierDetailDto getCourierDetails(Long courierId) {
        CourierRow courier = listCouriers().stream()
                .filter(c -> c.id().equals(courierId))
                .findFirst()
                .orElseThrow(() -> new DispatcherException(HttpStatus.NOT_FOUND, "COURIER_NOT_FOUND", "Courier not found."));

        List<Assignment> activeAssignments = assignmentRepository.findByCourierIdAndActiveTrue(courierId);
        List<AssignedParcelItemDto> items = activeAssignments.stream()
                .filter(a -> !isClosed(a.getParcel().getStatus()))
                .map(a -> {
                    Parcel p = a.getParcel();
                    return new AssignedParcelItemDto(
                            a.getId(),
                            p.getId(),
                            p.getTrackingNumber(),
                            p.getReceiverAddress(),
                            buildRouteSummary(p),
                            p.getStatus().name(),
                            a.getAssignedAt()
                    );
                })
                .toList();

        int deliveredToday = countDeliveredToday(courierId, activeAssignments);
        int failedToday = countFailedToday(courierId);

        return new CourierDetailDto(
                courier.id(),
                courier.name(),
                items.size(),
                deliveredToday,
                failedToday,
                items
        );
    }

    @Transactional(readOnly = true)
    public List<DispatcherParcelDto> getAllParcels(String query, String statusFilter) {
        Map<Long, String> courierNames = listCouriers().stream()
                .collect(Collectors.toMap(CourierRow::id, CourierRow::name));
        Map<Long, Assignment> activeByParcel = assignmentRepository.findByActiveTrue().stream()
                .collect(Collectors.toMap(a -> a.getParcel().getId(), a -> a, (a, b) -> a));

        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String filter = statusFilter == null ? "ALL" : statusFilter.trim().toUpperCase(Locale.ROOT);

        return parcelRepository.findAll().stream()
                .sorted(Comparator.comparing(Parcel::getId).reversed())
                .filter(p -> matchesSearch(p, q))
                .filter(p -> matchesTabFilter(p, filter))
                .map(p -> {
                    Assignment active = activeByParcel.get(p.getId());
                    Long cId = active != null ? active.getCourierId() : null;
                    String cName = cId != null ? courierNames.getOrDefault(cId, "Courier #" + cId) : null;
                    return new DispatcherParcelDto(
                            p.getId(),
                            p.getTrackingNumber(),
                            p.getSenderName(),
                            p.getReceiverName(),
                            p.getReceiverAddress(),
                            buildRouteSummary(p),
                            p.getStatus().name(),
                            cId,
                            cName,
                            p.getCreatedAt()
                    );
                })
                .toList();
    }

    @Transactional
    public AssignmentResponse assignOrReassignParcel(Long parcelId, Long courierId, String reason, String dispatcherActor) {
        if (parcelId == null || courierId == null) {
            throw new DispatcherException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "Parcel and courier are required.");
        }

        Parcel parcel = parcelRepository.findById(parcelId)
                .orElseThrow(() -> new DispatcherException(HttpStatus.NOT_FOUND, "PARCEL_NOT_FOUND", "Parcel not found."));

        if (isClosed(parcel.getStatus())) {
            throw new DispatcherException(HttpStatus.CONFLICT, "PARCEL_CLOSED", "Delivered, failed or cancelled parcels cannot be assigned.");
        }

        CourierRow courier = listCouriers().stream()
                .filter(c -> c.id().equals(courierId))
                .findFirst()
                .orElseThrow(() -> new DispatcherException(HttpStatus.NOT_FOUND, "COURIER_NOT_FOUND", "Selected courier does not exist."));

        Optional<Assignment> existingOpt = assignmentRepository.findByParcelIdAndActiveTrue(parcelId);
        boolean isReassign = existingOpt.isPresent();

        if (isReassign) {
            Assignment existing = existingOpt.get();
            if (existing.getCourierId().equals(courierId)) {
                throw new DispatcherException(HttpStatus.CONFLICT, "ALREADY_ASSIGNED", "Parcel is already assigned to " + courier.name() + ".");
            }
            existing.setActive(false);
            existing.setUnassignedAt(OffsetDateTime.now());
            existing.setReassignReason(reason != null && !reason.isBlank() ? reason.trim() : "Reassigned by dispatcher");
            assignmentRepository.save(existing);
        }

        Assignment saved = assignmentRepository.save(Assignment.builder()
                .parcel(parcel)
                .courierId(courier.id())
                .assignedBy(dispatcherActor != null && !dispatcherActor.isBlank() ? dispatcherActor : "dispatcher")
                .assignedAt(OffsetDateTime.now())
                .active(true)
                .reassignReason(isReassign ? reason : null)
                .build());

        syncCourierDeliveriesIfPresent(parcel, courier.id());

        return new AssignmentResponse(
                saved.getId(),
                parcel.getId(),
                parcel.getTrackingNumber(),
                courier.id(),
                courier.name(),
                saved.getAssignedAt(),
                isReassign
        );
    }

    private void syncCourierDeliveriesIfPresent(Parcel parcel, Long courierId) {
        try {
            Integer tableExists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'courier_deliveries'",
                    Integer.class
            );
            if (tableExists != null && tableExists > 0) {
                int updated = jdbcTemplate.update(
                        "UPDATE courier_deliveries SET courier_id = ? WHERE parcel_id = ?",
                        courierId, parcel.getId()
                );
                if (updated == 0) {
                    jdbcTemplate.update(
                            "INSERT INTO courier_deliveries (parcel_id, courier_id, scheduled_date, status) VALUES (?, ?, ?, ?)",
                            parcel.getId(), courierId, LocalDate.now(), courierStatusFor(parcel.getStatus())
                    );
                }
            }
        } catch (Exception ignored) {
            // Keep dispatcher assignment atomic even if courier_deliveries schema is absent in isolated tests
        }
    }

    private int countDeliveredToday(Long courierId, List<Assignment> activeAssignments) {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM courier_deliveries WHERE courier_id = ? AND status = 'DELIVERED' AND completed_at::date = CURRENT_DATE",
                    Integer.class, courierId
            );
            if (count != null && count > 0) return count;
        } catch (Exception ignored) {}

        return (int) activeAssignments.stream()
                .filter(a -> a.getParcel().getStatus() == ParcelStatus.DELIVERED)
                .count();
    }

    private int countFailedToday(Long courierId) {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM courier_deliveries WHERE courier_id = ? AND status = 'FAILED' AND completed_at::date = CURRENT_DATE",
                    Integer.class, courierId
            );
            return count != null ? count : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private boolean matchesSearch(Parcel p, String q) {
        if (q.isEmpty()) return true;
        return (p.getTrackingNumber() != null && p.getTrackingNumber().toLowerCase(Locale.ROOT).contains(q))
                || (p.getReceiverName() != null && p.getReceiverName().toLowerCase(Locale.ROOT).contains(q))
                || (p.getReceiverAddress() != null && p.getReceiverAddress().toLowerCase(Locale.ROOT).contains(q));
    }

    private boolean matchesTabFilter(Parcel p, String filter) {
        ParcelStatus st = p.getStatus();
        return switch (filter) {
            case "ALL", "" -> true;
            case "CREATED", "PENDING" -> isWaiting(st);
            case "IN_PROGRESS", "IN PROGRESS" ->
                    st == ParcelStatus.PICKED_UP || st == ParcelStatus.IN_TRANSIT || st == ParcelStatus.OUT_FOR_DELIVERY;
            case "DELIVERED" -> st == ParcelStatus.DELIVERED;
            case "FAILED" -> st == ParcelStatus.FAILED;
            case "CANCELLED" -> st == ParcelStatus.CANCELLED;
            default -> st.name().equals(filter);
        };
    }

    /** New parcels waiting for a courier: CREATED by the customer flow, PENDING by older/merchant flows. */
    static boolean isWaiting(ParcelStatus st) {
        return st == ParcelStatus.CREATED || st == ParcelStatus.PENDING;
    }

    /** Parcels no longer counted as courier workload. */
    static boolean isClosed(ParcelStatus st) {
        return st == ParcelStatus.DELIVERED || st == ParcelStatus.CANCELLED || st == ParcelStatus.FAILED;
    }

    /** courier_deliveries only knows courier statuses: a parcel waiting for pickup starts as PENDING. */
    static String courierStatusFor(ParcelStatus st) {
        return isWaiting(st) ? "PENDING" : st.name();
    }

    private UnassignedParcelDto toUnassignedDto(Parcel p) {
        return new UnassignedParcelDto(
                p.getId(),
                p.getTrackingNumber(),
                p.getSenderName(),
                p.getReceiverName(),
                p.getReceiverAddress(),
                buildRouteSummary(p),
                weightLabel(p),
                extractZoneLabel(p.getReceiverAddress()),
                p.getStatus().name(),
                p.getCreatedAt()
        );
    }

    private String buildRouteSummary(Parcel p) {
        String destination = extractCity(p.getReceiverAddress());
        BookingInfo booking = bookingInfo(p.getId());
        String origin = booking != null && booking.pickupAddress() != null && !booking.pickupAddress().isBlank()
                ? extractCity(booking.pickupAddress()) : "Colombo";
        return origin + " \u2192 " + destination;
    }

    private String weightLabel(Parcel p) {
        BookingInfo booking = bookingInfo(p.getId());
        if (booking == null || booking.weightKg() == null) return "Not provided";
        return booking.weightKg().stripTrailingZeros().toPlainString() + " kg";
    }

    /** Pickup address and weight from the customer's booking (Member 2's tables); null for merchant/legacy parcels. */
    private BookingInfo bookingInfo(Long parcelId) {
        if (parcelId == null) return null;
        try {
            List<BookingInfo> rows = jdbcTemplate.query(
                    "SELECT q.pickup_address, q.weight_kg FROM parcel_confirmations c "
                            + "JOIN delivery_quotes q ON q.id = c.quote_id WHERE c.parcel_id = ?",
                    (rs, n) -> new BookingInfo(rs.getString("pickup_address"), rs.getBigDecimal("weight_kg")),
                    parcelId);
            return rows == null || rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    private record BookingInfo(String pickupAddress, java.math.BigDecimal weightKg) {}

    private String extractCity(String address) {
        if (address == null || address.isBlank()) return "Destination";
        String[] parts = address.split(",");
        return parts[parts.length - 1].trim();
    }

    private String extractZoneLabel(String address) {
        String city = extractCity(address).toLowerCase(Locale.ROOT);
        if (city.contains("colombo") || city.contains("gampaha") || city.contains("kalutara")) {
            return "Western Province (Zone A)";
        }
        return city.substring(0, 1).toUpperCase(Locale.ROOT) + city.substring(1) + " Zone";
    }
}
