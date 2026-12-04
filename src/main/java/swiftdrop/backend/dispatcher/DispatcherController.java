package swiftdrop.backend.dispatcher;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.dispatcher.DispatcherModels.AssignParcelRequest;
import swiftdrop.backend.dispatcher.DispatcherModels.AssignmentResponse;
import swiftdrop.backend.dispatcher.DispatcherModels.CourierDetailDto;
import swiftdrop.backend.dispatcher.DispatcherModels.CourierWorkloadDto;
import swiftdrop.backend.dispatcher.DispatcherModels.DispatcherParcelDto;
import swiftdrop.backend.dispatcher.DispatcherModels.UnassignedParcelDto;

import java.util.List;
import java.util.Map;

@RestController
@Profile("!worker")
@RequestMapping("/api/dispatcher")
@RequiredArgsConstructor
public class DispatcherController {

    private final DispatcherService dispatcherService;

    @GetMapping("/unassigned-parcels")
    public List<UnassignedParcelDto> getUnassignedParcels() {
        return dispatcherService.getUnassignedParcels();
    }

    @GetMapping("/workloads")
    public List<CourierWorkloadDto> getWorkloads() {
        return dispatcherService.getCourierWorkloads();
    }

    @GetMapping("/couriers/{courierId}")
    public CourierDetailDto getCourierDetails(@PathVariable Long courierId) {
        return dispatcherService.getCourierDetails(courierId);
    }

    @GetMapping("/parcels")
    public List<DispatcherParcelDto> getAllParcels(
            @RequestParam(required = false) String query,
            @RequestParam(required = false, defaultValue = "ALL") String status
    ) {
        return dispatcherService.getAllParcels(query, status);
    }

    @PostMapping("/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentResponse assignParcel(
            @RequestBody AssignParcelRequest request,
            @RequestHeader(value = "X-User-Subject", required = false, defaultValue = "dispatcher") String actor
    ) {
        return dispatcherService.assignOrReassignParcel(
                request.parcelId(),
                request.courierId(),
                request.reason(),
                actor
        );
    }

    @PutMapping("/assignments/{parcelId}/reassign")
    public AssignmentResponse reassignParcel(
            @PathVariable Long parcelId,
            @RequestBody AssignParcelRequest request,
            @RequestHeader(value = "X-User-Subject", required = false, defaultValue = "dispatcher") String actor
    ) {
        return dispatcherService.assignOrReassignParcel(
                parcelId,
                request.courierId(),
                request.reason(),
                actor
        );
    }

    @ExceptionHandler(DispatcherException.class)
    public ResponseEntity<?> handleDispatcherException(DispatcherException ex) {
        return ResponseEntity.status(ex.getStatus())
                .body(Map.of("code", ex.getCode(), "message", ex.getMessage()));
    }
}