package swiftdrop.backend.deliveryrequest;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.deliveryrequest.api.DeliveryApiErrors;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class DeliveryApiErrorsScopeTests {
    @Test void memberTwoAdviceDoesNotRewriteAnotherControllersValidationContract() {
        // Local test class cannot be component-scanned into the application context.
        @RestController class OtherMemberController {
            @GetMapping("/fixture/other-member") public String validation() {
                throw new IllegalArgumentException("Other member owns this validation contract");
            }
        }
        var mvc = MockMvcBuilders.standaloneSetup(new OtherMemberController())
                .setControllerAdvice(new DeliveryApiErrors()).build();
        var failure = assertThrows(ServletException.class, () -> mvc.perform(get("/fixture/other-member")));
        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
    }
}
