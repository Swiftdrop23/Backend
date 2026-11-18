package swiftdrop.backend.courier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.time.LocalDate;
import java.util.*;
import static swiftdrop.backend.courier.CourierModels.*;

@RestController
@RequestMapping("/api/v1/courier/deliveries")
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class CourierController {
    private final CourierService service;
    public CourierController(CourierService service) { this.service = service; }

    // Fail closed until Member 1 installs the authenticated principal + COURIER role.
    // Never accept a browser-supplied courier ID or identity header.
    private String subject(HttpServletRequest request) {
        if (request.getUserPrincipal() == null) throw new CourierException(HttpStatus.UNAUTHORIZED, "Sign in to continue.");
        if (!request.isUserInRole("COURIER")) throw new CourierException(HttpStatus.FORBIDDEN, "Courier access required.");
        return request.getUserPrincipal().getName();
    }
    @GetMapping
    public List<Delivery> list(HttpServletRequest request, @RequestParam LocalDate date) { return service.list(subject(request), date); }
    @GetMapping("/{id}")
    public Delivery get(HttpServletRequest request, @PathVariable long id) { return service.get(subject(request), id); }
    @PatchMapping("/{id}/status")
    public Delivery update(HttpServletRequest request, @PathVariable long id, @Valid @RequestBody StatusUpdate update) { return service.update(subject(request), id, update); }
    @PostMapping(value = "/{id}/proof", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, UUID> upload(HttpServletRequest request, @PathVariable long id, @RequestPart MultipartFile file) { return Map.of("id", service.upload(subject(request), id, file)); }
    @GetMapping("/{id}/proof/{proofId}")
    public ResponseEntity<byte[]> proof(HttpServletRequest request, @PathVariable long id, @PathVariable UUID proofId) {
        Proof proof = service.proof(subject(request), id, proofId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(proof.contentType()))
                .header("X-Content-Type-Options", "nosniff").header("Content-Disposition", "attachment; filename=proof")
                .cacheControl(CacheControl.noStore()).body(proof.content());
    }
    @ExceptionHandler(CourierException.class)
    public ResponseEntity<Map<String, String>> courierError(CourierException error) { return ResponseEntity.status(error.status()).body(Map.of("message", error.getMessage())); }
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, String>> validationError(Exception ignored) { return ResponseEntity.badRequest().body(Map.of("message", "Check the request fields and try again.")); }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> uploadError() { return ResponseEntity.status(413).body(Map.of("message", "Choose a JPEG or PNG up to 5 MB.")); }
}
