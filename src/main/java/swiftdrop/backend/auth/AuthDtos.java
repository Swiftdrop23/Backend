package swiftdrop.backend.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request/response shapes. Field names match what the React app already sends and expects. */
public final class AuthDtos {
    private AuthDtos() {}

    /** role is optional: the role-specific login forms send it so a courier cannot sign in on the customer form. */
    public record LoginRequest(
            @NotBlank(message = "Email is required.") @Email(message = "Enter a valid email address.") String email,
            @NotBlank(message = "Password is required.") @Size(max = 200, message = "Password is too long.") String password,
            String role) {}

    public record RegisterCustomerRequest(
            @NotBlank(message = "Full name is required.") @Size(max = 120, message = "Full name is too long.") String fullName,
            @NotBlank(message = "Email is required.") @Email(message = "Enter a valid email address.") String email,
            @NotBlank(message = "Phone number is required.") String phone,
            @NotBlank(message = "Password is required.") String password) {}

    public record RegisterMerchantRequest(
            @NotBlank(message = "Business name is required.") @Size(max = 200, message = "Business name is too long.") String businessName,
            @NotBlank(message = "Registration number is required.") @Size(max = 100, message = "Registration number is too long.") String registrationNo,
            @NotBlank(message = "Contact name is required.") @Size(max = 120, message = "Contact name is too long.") String fullName,
            @NotBlank(message = "Email is required.") @Email(message = "Enter a valid email address.") String email,
            @NotBlank(message = "Phone number is required.") String phone,
            @NotBlank(message = "Business address is required.") @Size(max = 500, message = "Address is too long.") String address,
            @NotBlank(message = "Password is required.") String password) {}

    public record ForgotPasswordRequest(
            @NotBlank(message = "Email is required.") @Email(message = "Enter a valid email address.") String email) {}

    public record ResetPasswordRequest(
            @NotBlank(message = "The reset link is invalid.") String token,
            @NotBlank(message = "Password is required.") String password) {}

    public record UserView(String name, String role) {}

    public record SessionResponse(String token, UserView user) {}

    public record OkResponse(boolean ok) {}

    public record ProfileView(String fullName, String email, String phone) {}

    public record UpdateProfileRequest(
            @NotBlank(message = "Full name is required.") @Size(max = 120, message = "Full name is too long.") String fullName,
            String email,
            String phone) {}

    public record ChangePasswordRequest(
            @NotBlank(message = "Current password is required.") String currentPassword,
            @NotBlank(message = "New password is required.") String newPassword) {}

    public record Address(Long id, String label, String address) {}

    public record AddressRequest(
            Long id,
            @NotBlank(message = "Label is required.") @Size(max = 60, message = "Label is too long.") String label,
            @NotBlank(message = "Address is required.") @Size(max = 500, message = "Address is too long.") String address) {}

    public record AdminUserView(long id, String fullName, String email, String role, String status, String businessName) {}

    public record CreateStaffRequest(
            @NotBlank(message = "Full name is required.") @Size(max = 120, message = "Full name is too long.") String fullName,
            @NotBlank(message = "Email is required.") @Email(message = "Enter a valid email address.") String email,
            String phone,
            @NotNull(message = "Role is required.") Role role,
            @NotBlank(message = "A temporary password is required.") String password) {}

    public record StatusRequest(@NotNull(message = "Status is required.") AccountStatus status) {}
}
