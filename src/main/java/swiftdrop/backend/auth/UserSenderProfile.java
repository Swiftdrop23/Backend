package swiftdrop.backend.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import swiftdrop.backend.parcel.CustomerSenderProfile;
import java.util.Optional;

/** Gives the parcel module the sender's name from the users table. */
@Component
@Profile("!worker")
public class UserSenderProfile implements CustomerSenderProfile {
    private final UserRepository users;

    public UserSenderProfile(UserRepository users) { this.users = users; }

    @Override
    public Optional<String> senderName(String authenticatedCustomerId) {
        try {
            return users.findById(Long.parseLong(authenticatedCustomerId)).map(UserAccount::fullName);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
