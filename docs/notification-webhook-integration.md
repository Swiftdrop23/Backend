# Notifications and webhooks

The notification and webhook modules use the five V6 tables. For a database with V6 installed, set `SWIFTDROP_NOTIFICATION_CAPTURE_ENABLED=true` to record customer notifications. The existing customer confirmation and cancellation flows already record their updates.

## Team integration

- Customer requests use `CustomerIdentityProvider`. Merchant requests use the authenticated servlet principal and the `MERCHANT` role. The merchant principal name should be the same stable account ID the order workflow supplies. Failed webhook administration uses the existing admin session guard.
- Call `ParcelStatusNotifications.record(eventId, trackingNumber, status, customerId, merchantId)` once per successful status transition, inside the same transaction. Use a stable event UUID and customer or merchant IDs resolved from stored ownership. Pass null for an inapplicable account. The service writes the in-app notification and queues the merchant webhook.
- Set `SWIFTDROP_WEBHOOK_WORKER_ENABLED=true` and `SWIFTDROP_WEBHOOK_ALLOWED_ENDPOINTS` to the comma-separated approved HTTPS endpoint URLs to enable webhook delivery.

## Email and SMS

Set `SWIFTDROP_NOTIFICATION_RELAY_URL` to the team's HTTPS relay. If it requires a bearer token, supply `SWIFTDROP_NOTIFICATION_RELAY_TOKEN` on the backend. After the notification transaction commits, the backend sends one JSON request for each enabled channel on an enabled parcel status. The relay receives `channel`, `customerId`, `trackingNumber`, `status` and `message`. It resolves the customer's verified contact details and submits the message to the provider.

The `Idempotency-Key` header identifies one notification and channel. Relay errors are logged. Automatic redelivery is implemented for merchant webhooks. Email and SMS redelivery is the relay's responsibility after it accepts a request.

## Frontend configuration

Set `VITE_API_URL` to the backend API base URL, including `/api`, before starting or building the frontend. For local development, use `http://127.0.0.1:8080/api`. These screens require an authenticated backend session.
