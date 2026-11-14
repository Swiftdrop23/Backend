package swiftdrop.backend.auth;

public record UserAccount(long id, String email, String passwordHash, String fullName, String phone, Role role,
                          AccountStatus status, String googleId, String businessName, String registrationNo,
                          String businessAddress) {}
