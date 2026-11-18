package swiftdrop.backend.merchant.registration;

/** JSON shape of the frontend's MerchantApplication type. The password hash is never included. */
public record MerchantApplicationView(
        String id,
        String businessName,
        String registrationNo,
        String contactName,
        String email,
        String phone,
        String address,
        String status,
        String submittedAt,
        String rejectionReason,
        String reviewedBy,
        String reviewedAt
) {
    public static MerchantApplicationView from(Merchant m) {
        return new MerchantApplicationView(
                m.getId() == null ? null : String.valueOf(m.getId()),
                m.getBusinessName(),
                m.getRegistrationNo(),
                m.getContactName(),
                m.getEmail(),
                m.getPhone(),
                m.getAddress(),
                m.getStatus().name(),
                m.getSubmittedAt() == null ? null : m.getSubmittedAt().toString(),
                m.getRejectionReason(),
                m.getReviewedBy(),
                m.getReviewedAt() == null ? null : m.getReviewedAt().toString());
    }
}
