package swiftdrop.backend.auth;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import swiftdrop.backend.parcel.CustomerSenderProfile;

import java.util.Optional;

/** Supplies the sender name for confirmed parcels from the customer's profile (Member 1). */
@Component
@Primary
public class UserSenderProfile implements CustomerSenderProfile {

    private final UserStore users;

    public UserSenderProfile(UserStore users) {
        this.users = users;
    }

    @Override
    public Optional<String> senderName(String authenticatedCustomerId) {
        if (authenticatedCustomerId == null || authenticatedCustomerId.isBlank()) {
            return Optional.empty();
        }
        return users.findById(authenticatedCustomerId)
                .filter(UserStore.UserRecord::enabled)
                .map(UserStore.UserRecord::fullName)
                .filter(name -> !name.isBlank());
    }
}
