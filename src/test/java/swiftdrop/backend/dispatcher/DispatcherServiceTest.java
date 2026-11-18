package swiftdrop.backend.dispatcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import swiftdrop.backend.dispatcher.DispatcherModels.AssignmentResponse;
import swiftdrop.backend.dispatcher.DispatcherModels.CourierWorkloadDto;
import swiftdrop.backend.dispatcher.DispatcherModels.DispatcherParcelDto;
import swiftdrop.backend.dispatcher.DispatcherModels.UnassignedParcelDto;
import swiftdrop.backend.parcel.Parcel;
import swiftdrop.backend.parcel.ParcelRepository;
import swiftdrop.backend.parcel.ParcelStatus;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DispatcherServiceTest {

    @Mock
    private ParcelRepository parcelRepository;

    @Mock
    private AssignmentRepository assignmentRepository;

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private DispatcherService dispatcherService;

    private Parcel mockParcel(Long id, String tracking, String address, ParcelStatus status) {
        Parcel p = mock(Parcel.class);
        lenient().when(p.getId()).thenReturn(id);
        lenient().when(p.getTrackingNumber()).thenReturn(tracking);
        lenient().when(p.getSenderName()).thenReturn("Kasun");
        lenient().when(p.getReceiverName()).thenReturn("Nimal");
        lenient().when(p.getReceiverAddress()).thenReturn(address);
        lenient().when(p.getStatus()).thenReturn(status);
        return p;
    }

    private void stubCouriers(List<DispatcherService.CourierRow> couriers) {
        when(jdbcTemplate.query(
                eq("SELECT id, user_subject FROM courier_profiles ORDER BY id ASC"),
                ArgumentMatchers.<RowMapper<DispatcherService.CourierRow>>any()
        )).thenReturn(couriers);
    }

    @Test
    void getUnassignedParcels_returnsOnlyPendingParcelsWithoutActiveAssignments() {
        Parcel pendingUnassigned = mockParcel(1L, "SD-1001", "No 12, Galle Road, Colombo", ParcelStatus.PENDING);
        Parcel pendingAssigned = mockParcel(2L, "SD-1002", "No 5, Temple Road, Kandy", ParcelStatus.PENDING);
        Parcel deliveredParcel = mockParcel(3L, "SD-1003", "No 8, Main St, Galle", ParcelStatus.DELIVERED);

        Assignment existingAssignment = Assignment.builder()
                .id(10L)
                .parcel(pendingAssigned)
                .courierId(100L)
                .active(true)
                .build();

        when(assignmentRepository.findByActiveTrue()).thenReturn(List.of(existingAssignment));
        when(parcelRepository.findAll()).thenReturn(List.of(pendingUnassigned, pendingAssigned, deliveredParcel));

        List<UnassignedParcelDto> result = dispatcherService.getUnassignedParcels();

        assertEquals(1, result.size());
        assertEquals("SD-1001", result.get(0).trackingNumber());
        assertEquals("Colombo → Colombo", result.get(0).routeSummary());
    }

    @Test
    void assignOrReassignParcel_assignsUnassignedParcelSuccessfully() {
        Parcel parcel = mockParcel(1L, "SD-2001", "No 45, Peradeniya Rd, Kandy", ParcelStatus.PENDING);
        stubCouriers(List.of(new DispatcherService.CourierRow(5L, "Courier A")));

        when(parcelRepository.findById(1L)).thenReturn(Optional.of(parcel));
        when(assignmentRepository.findByParcelIdAndActiveTrue(1L)).thenReturn(Optional.empty());
        when(assignmentRepository.save(any(Assignment.class))).thenAnswer(inv -> {
            Assignment a = inv.getArgument(0);
            a.setId(99L);
            return a;
        });

        AssignmentResponse response = dispatcherService.assignOrReassignParcel(1L, 5L, null, "dispatcher@swiftdrop.com");

        assertEquals(1L, response.parcelId());
        assertEquals(5L, response.courierId());
        assertEquals("Courier A", response.courierName());
        assertFalse(response.reassigned());
        verify(assignmentRepository, times(1)).save(any(Assignment.class));
    }

    @Test
    void assignOrReassignParcel_preventsDuplicateAssignmentToSameCourier() {
        Parcel parcel = mockParcel(1L, "SD-2002", "No 10, Negombo Rd, Kurunegala", ParcelStatus.PENDING);
        stubCouriers(List.of(new DispatcherService.CourierRow(5L, "Courier A")));

        Assignment active = Assignment.builder()
                .id(50L)
                .parcel(parcel)
                .courierId(5L)
                .active(true)
                .build();

        when(parcelRepository.findById(1L)).thenReturn(Optional.of(parcel));
        when(assignmentRepository.findByParcelIdAndActiveTrue(1L)).thenReturn(Optional.of(active));

        DispatcherException ex = assertThrows(
                DispatcherException.class,
                () -> dispatcherService.assignOrReassignParcel(1L, 5L, null, "dispatcher")
        );

        assertTrue(ex.getMessage().contains("already assigned"));
        verify(assignmentRepository, never()).save(any(Assignment.class));
    }

    @Test
    void assignOrReassignParcel_deactivatesOldAssignmentWhenReassigningToNewCourier() {
        Parcel parcel = mockParcel(1L, "SD-2003", "No 22, Matara Rd, Galle", ParcelStatus.IN_TRANSIT);
        stubCouriers(List.of(
                new DispatcherService.CourierRow(5L, "Courier A"),
                new DispatcherService.CourierRow(6L, "Courier B")
        ));

        Assignment oldAssignment = Assignment.builder()
                .id(51L)
                .parcel(parcel)
                .courierId(5L)
                .active(true)
                .build();

        when(parcelRepository.findById(1L)).thenReturn(Optional.of(parcel));
        when(assignmentRepository.findByParcelIdAndActiveTrue(1L)).thenReturn(Optional.of(oldAssignment));
        when(assignmentRepository.save(any(Assignment.class))).thenAnswer(inv -> inv.getArgument(0));

        AssignmentResponse response = dispatcherService.assignOrReassignParcel(
                1L, 6L, "Balancing courier workload", "dispatcher"
        );

        assertTrue(response.reassigned());
        assertEquals(6L, response.courierId());
        assertEquals("Courier B", response.courierName());
        assertFalse(oldAssignment.isActive());
        assertNotNull(oldAssignment.getUnassignedAt());

        ArgumentCaptor<Assignment> captor = ArgumentCaptor.forClass(Assignment.class);
        verify(assignmentRepository, times(2)).save(captor.capture());
        Assignment newlySaved = captor.getAllValues().get(1);
        assertTrue(newlySaved.isActive());
        assertEquals(6L, newlySaved.getCourierId());
    }

    @Test
    void assignOrReassignParcel_rejectsDeliveredOrCancelledParcel() {
        Parcel delivered = mockParcel(4L, "SD-2004", "Colombo", ParcelStatus.DELIVERED);
        when(parcelRepository.findById(4L)).thenReturn(Optional.of(delivered));

        assertThrows(
                DispatcherException.class,
                () -> dispatcherService.assignOrReassignParcel(4L, 5L, null, "dispatcher")
        );
    }

    @Test
    void getCourierWorkloads_calculatesActiveCountsPerCourier() {
        stubCouriers(List.of(
                new DispatcherService.CourierRow(1L, "Courier A"),
                new DispatcherService.CourierRow(2L, "Courier B")
        ));

        Parcel inTransit = mockParcel(10L, "SD-3001", "Colombo", ParcelStatus.IN_TRANSIT);
        Parcel delivered = mockParcel(11L, "SD-3002", "Kandy", ParcelStatus.DELIVERED);

        Assignment a1 = Assignment.builder().id(1L).parcel(inTransit).courierId(1L).active(true).build();
        Assignment a2 = Assignment.builder().id(2L).parcel(delivered).courierId(1L).active(true).build();

        when(assignmentRepository.findByActiveTrue()).thenReturn(List.of(a1, a2));

        List<CourierWorkloadDto> workloads = dispatcherService.getCourierWorkloads();

        assertEquals(2, workloads.size());
        assertEquals(1, workloads.get(0).activeCount());
        assertEquals(1, workloads.get(0).inTransitCount());
        assertEquals(0, workloads.get(1).activeCount());
    }

    @Test
    void getAllParcels_filtersBySearchQueryAndStatusTab() {
        Parcel p1 = mockParcel(1L, "SD-9001", "Colombo", ParcelStatus.PENDING);
        Parcel p2 = mockParcel(2L, "SD-9002", "Kandy", ParcelStatus.IN_TRANSIT);

        stubCouriers(List.of());
        when(assignmentRepository.findByActiveTrue()).thenReturn(List.of());
        when(parcelRepository.findAll()).thenReturn(List.of(p1, p2));

        List<DispatcherParcelDto> filtered = dispatcherService.getAllParcels("9002", "IN_PROGRESS");

        assertEquals(1, filtered.size());
        assertEquals("SD-9002", filtered.get(0).trackingNumber());
    }
}