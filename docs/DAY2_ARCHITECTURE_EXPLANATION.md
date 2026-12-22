# Day 2 Architecture Explanation

## 1. Modular monolith

Tomato Live is a modular monolith: one deployable Spring Boot application with separate Java packages for authentication, restaurants, orders, riders and dispatch. This avoids network and deployment overhead while keeping module boundaries.

## 2. Controller-Service-Repository

**Controller** classes receive HTTP requests and validation DTOs. They remain thin.

**Service** classes enforce ownership, status transitions, idempotency and dispatch decisions.

**Repository** interfaces provide JPA and PostgreSQL operations.

**Entity** classes map to database tables; they are not exposed directly through REST APIs.

**DTO** classes define public request and response contracts.

## 3. Authentication and JWT

`AuthController`, `AuthService`, `JwtService` and `JwtAuthenticationFilter` implement authentication.

JWT claims contain the user ID, email and role. The filter converts the token into `AuthenticatedUser`. Spring Security uses role authorities and endpoint rules.

Problem: protected APIs need a reliable caller identity.  
Why: roles and ownership must not be supplied in request bodies.  
Failure: missing or invalid tokens return `401`; insufficient role or ownership returns `403`.

## 4. Restaurant and menu model

`Restaurant` contains an owner reference. `MenuItem` belongs to a restaurant.

`RestaurantService.findOwnedRestaurant` verifies the JWT user owns the restaurant. Administrators are also permitted to manage restaurants.

Public browsing excludes inactive restaurants and unavailable menu items.

## 5. Order and menu items

`Order` belongs to a customer and restaurant. `OrderItem` stores the historical item name and price so later menu changes do not alter an existing order.

`OrderService` validates restaurant activity and, when items are supplied, checks menu availability and ownership. It compares menu item totals with the submitted order total.

## 6. Idempotency

An order unique key is `(customer_id, idempotency_key)`. A SHA-256 payload hash includes customer, restaurant, total and normalized items.

The native insert uses PostgreSQL `ON CONFLICT DO NOTHING`, making concurrent and multi-instance behavior safe. Matching payloads return the existing order; conflicting payloads return `409`.

## 7. Order state machine

Implemented states:

```text
PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED
```

`CANCELLED` is also allowed before pickup under the service rules.

`Order.transitionTo` records transition timestamps. `OrderService.requireTransition` rejects invalid transitions.

- Customer: can cancel only `PLACED`.
- Restaurant: can cancel `PLACED` or `ACCEPTED`.
- Restaurant: accepts and marks READY.
- Assigned rider: marks PICKED_UP and DELIVERED.

## 8. Database transactions

Spring `@Transactional` groups entity and repository changes. Critical offer acceptance uses pessimistic database locks:

- Lock the rider offer.
- Lock the order.
- Lock the rider.
- Check status, expiry, assignment and capacity.
- Assign and increment capacity.

PostgreSQL row locks serialize conflicting acceptance. V4 also adds one-accepted-offer-per-order and active-count capacity constraints.

## 9. Riders

`Rider` stores capacity, active deliveries, availability and the last-seen location mirror.

`RiderService` creates a default rider profile on first use. It requires a location before an offline rider becomes online.

The database stores authoritative rider state for assignments. Redis stores fast-changing GEO and availability data.

## 10. Redis GEO

`RiderLocationStore` is an interface. `RedisRiderLocationStore` uses:

- GEO key: rider latitude/longitude
- Hash: rider availability
- Sorted set: last-seen epoch millisecond

The nearby search uses a 10-kilometer radius in the current dispatch implementation.

Stale location cleanup runs every 15 seconds and marks riders offline after 60 seconds. Redis runtime operations require Redis.

## 11. RabbitMQ

The dispatch exchange is `tomato.dispatch`, queue is `tomato.dispatch.ready`, and routing key is `order.ready`.

REST processing and dispatch processing are intentionally separate:

- REST confirms order lifecycle or state changes.
- The dispatch outbox stores work transactionally.
- `DispatchOutboxPublisher` publishes pending entries asynchronously.
- `DispatchConsumer` processes background dispatch messages.

RabbitMQ runtime operations require RabbitMQ. The consumer can be disabled with `DISPATCH_ENABLED=false`.

## 12. Transactional outbox

`DispatchOutbox` stores an order payload, status, attempts and next retry time. Database creation is in the order transaction. Publishing then marks `PUBLISHED`.

RabbitMQ failure is not hidden: publisher retries use backoff and outbox status `FAILED`.

This is safer than publishing directly inside the HTTP request because the database and broker cannot participate in one standard transaction.

## 13. Rider offers

`RiderOfferService.assignNext` searches nearby riders and creates one 30-second `OFFERED` row for the next eligible rider.

Offer rejection creates a replacement attempt. Expired offers are marked `EXPIRED` and reassigned.

Acceptance rejects inactive, expired or already reassigned offers. Locking and partial unique constraints prevent duplicate accepted offers.

## 14. What happens on failure

- Missing JWT: `401 UNAUTHORIZED`
- Wrong role or ownership: `403 FORBIDDEN`
- Missing restaurant/order/rider: `404 NOT_FOUND`
- Inactive, conflicting or invalid transition: `409 CONFLICT`
- Redis unavailable: `503 REDIS_UNAVAILABLE`
- RabbitMQ unavailable: outbox retains pending or failed work for later retry

## 15. Testing through Swagger

See [DAY2_SWAGGER_TESTING_GUIDE.md](./DAY2_SWAGGER_TESTING_GUIDE.md).

Use one Swagger browser session, authorize with each role, and copy the UUIDs returned by the API. Keep separate JWT values for customer, restaurant owner and rider.
