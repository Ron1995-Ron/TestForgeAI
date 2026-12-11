# Orders API documentation

GET /api/v1/orders returns a paginated list of the signed-in customer's orders. The page and size parameters control paging. Size is capped at 50 and defaults to 20.

Each order has an id, a status, a created timestamp, and a total in cents. Order statuses are PENDING, PAID, SHIPPED, DELIVERED, and CANCELLED.

Cancelling is allowed only while the status is PENDING. POST /api/v1/orders/{id}/cancel returns 409 for any other status.

Requests without a valid bearer token receive 401 Unauthorized.
