package swiftdrop.backend.notification;

record ParcelNotificationEvent(long id, String customerId, String trackingNumber, String status) {
    String preferenceKey() {
        return switch (status) {
            case "PICKED_UP" -> "picked_up";
            case "OUT_FOR_DELIVERY" -> "out_for_delivery";
            case "DELIVERED" -> "delivered";
            case "FAILED" -> "failed";
            default -> "";
        };
    }

    String message() {
        return switch (status) {
            case "PICKED_UP" -> "Your parcel " + trackingNumber + " was picked up.";
            case "OUT_FOR_DELIVERY" -> "Your parcel " + trackingNumber + " is out for delivery.";
            case "DELIVERED" -> "Your parcel " + trackingNumber + " was delivered.";
            case "FAILED" -> "Delivery failed for parcel " + trackingNumber + ".";
            default -> "Parcel " + trackingNumber + " was updated.";
        };
    }
}
