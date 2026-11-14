package swiftdrop.backend.auth;

public record NewUser(String email, String passwordHash, String fullName, String phone, Role role,
                      AccountStatus status, String googleId, String businessName, String registrationNo,
                      String businessAddress) {}
