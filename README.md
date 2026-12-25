# Tomato Live Backend

Tomato Live is a modular-monolith Spring Boot backend for food ordering and
initial delivery dispatch. It supports JWT authentication, restaurant and menu
management, customer orders, order lifecycle transitions, rider availability,
Redis GEO location storage, signed payment webhooks and RabbitMQ dispatch
infrastructure.

## Current implementation status

| Area | Status |
|---|---|
| Authentication and JWT | Implemented |
| Restaurant and menu management | Implemented |
| Customer order creation and history | Implemented |
| Order lifecycle and cancellation | Implemented |
| Rider profile and availability | Implemented |
| Redis rider location abstraction | GEO discovery and online/freshness filtering implemented; Redis was unavailable during the latest runtime audit |
| RabbitMQ dispatch and transactional outbox | Durable topology and asynchronous publish/consume verified against local RabbitMQ 4.4.2; nack/return and broker DLQ integration tests remain Docker-gated |
| Rider offers and assignment | Distance-ranked offers, persisted expiry, single active offer and capacity locking implemented; PostgreSQL concurrency test requires Docker |
| Payment webhooks | HMAC-SHA256 verification, replay-window validation, event idempotency, exact order-amount validation and transactional payment/outbox updates implemented |
| Live tracking | Not implemented |
| AI support | Not implemented |
| Deployment | Not implemented |

## Technology

- Java 21
- Spring Boot 4.2.1
- Maven
- PostgreSQL 18.4
- Flyway
- Spring Data JPA
- Spring Security
- JJWT
- BCrypt
- Spring Data Redis
- Spring AMQP and RabbitMQ
- SpringDoc OpenAPI
- JUnit 5, Mockito and Testcontainers

## Architecture

The project is one deployable modular monolith. REST modules share PostgreSQL
but keep separate package and service boundaries.

```mermaid
flowchart LR
    Customer["Customer"]
    Owner["Restaurant Owner"]
    Rider["Rider"]
    Swagger["Swagger / OpenAPI"]

    subgraph App["Spring Boot Modular Monolith"]
        Security["Spring Security + JWT"]
        Auth["Authentication Module"]
        Restaurants["Restaurant + Menu Module"]
        Orders["Order Management Module"]
        Riders["Rider Management Module"]
        Dispatch["Dispatch Module"]
        Outbox["Dispatch Outbox"]
        Publisher["Outbox Publisher"]
        Consumer["Background Dispatch Consumer"]
        Offers["Rider Offer + Assignment"]
    end

    PG["PostgreSQL 18<br/>Source of Truth"]
    Flyway["Flyway Migrations"]
    Redis["Redis GEO + Availability"]
    Rabbit["RabbitMQ"]
    Queue["tomato.dispatch.ready"]
    DeadLetter["tomato.dispatch.dead"]

    Customer --> Swagger
    Owner --> Swagger
    Rider --> Swagger
    Swagger --> Security
    Security --> Auth
    Security --> Restaurants
    Security --> Orders
    Security --> Riders
    Security --> Dispatch

    Auth --> PG
    Restaurants --> PG
    Orders --> PG
    Riders --> PG
    Dispatch --> PG
    Flyway --> PG
    Outbox --> PG

    Orders -->|READY creates outbox row in same transaction| Outbox
    Publisher -->|Claim due rows with SKIP LOCKED| Outbox
    Publisher -->|Persistent JSON + correlated confirm| Rabbit
    Rabbit --> Queue
    Queue --> Consumer
    Consumer -.->|Redis outage: schedule durable outbox retry| Outbox
    Consumer -.->|Other failures: retry then confirmed republish| DeadLetter
    Consumer --> Offers
    Offers --> PG
    Offers --> Riders
    Riders --> Redis
    Redis -->|Nearby ONLINE rider IDs| Offers
```

Legend:

- Solid PostgreSQL and application relationships are implemented.
- Redis and RabbitMQ require running services for full runtime verification.
- PostgreSQL is the source of truth; the concurrency test is Docker-gated.

### Synchronous REST flow

Registration, login, restaurant management, order creation, order retrieval,
state transitions and rider profile requests use synchronous Spring REST
controllers. The caller receives an HTTP response from the application.

### Asynchronous dispatch flow

The REST order flow persists a dispatch outbox row in the same transaction
that marks an order READY. It does not search for riders or call RabbitMQ in
the request thread. `DispatchOutboxPublisher` claims due rows with
`FOR UPDATE SKIP LOCKED`, publishes persistent JSON, and marks a row published
only after a positive publisher confirm and no mandatory return.
`DispatchConsumer` performs rider selection asynchronously. No-rider outcomes
reschedule the persisted outbox row. A Redis connection failure also returns
the event to the durable outbox retry schedule; other listener failures retry
and the recoverer confirms a republish to the dead-letter queue. The
pre-existing main queue's durable declaration is unchanged.

## Module responsibilities

| Module | Responsibility |
|---|---|
| `auth` | Registration, login, JWT generation and validation |
| `user` | User entity and repository |
| `restaurant` | Restaurant ownership, restaurants and menus |
| `order` | Idempotency, order retrieval, items and lifecycle |
| `rider` | Availability, GPS location, capacity and offers |
| `dispatch` | RabbitMQ configuration, outbox and consumer |
| `common` | Enums, exceptions and shared responses |
| `config` | Security and OpenAPI configuration |

## Database design

Flyway migrations are:

- V1: users, restaurants and initial orders
- V2: convert `request_hash` to `VARCHAR(64)`
- V3: menus, order items, lifecycle fields, riders, offers and outbox
- V4: assignment capacity and single accepted offer guards
- V5: one active offer per order and an index for due outbox work

PostgreSQL is the source of truth for users, ownership, orders, lifecycle,
menus, riders, offers and dispatch work.

Important constraints include:

- Unique lower-case email indexes
- `(customer_id, idempotency_key)` order uniqueness
- Menu and order-item price and quantity checks
- Valid order lifecycle status values
- Unique rider user
- Rider capacity check
- Unique order/rider offer pair
- Unique accepted offer per order
- Unique active offer per order
- Unique outbox row per order

## Redis design

`RiderLocationStore` is the service abstraction. `RedisRiderLocationStore`
uses Redis:

- GEO key for latitude/longitude
- Hash for rider availability
- Sorted set for last-seen timestamps

Location ping updates:

1. Update the PostgreSQL rider mirror.
2. Add the rider to the Redis GEO key.
3. Update availability.
4. Update the last-seen sorted set.

Stale riders are marked offline after 60 seconds. Nearby search uses a
configurable radius (`DISPATCH_RADIUS_KM`, default 10 km), Redis
ascending-distance order and both Redis and PostgreSQL freshness/availability
checks.

Redis runtime operations are not claimed verified unless Redis is running.

## RabbitMQ dispatch design

`DispatchRabbitConfig` defines durable topology:

- Exchange: `tomato.dispatch`
- Queue: `tomato.dispatch.ready`
- Routing key: `order.ready`
- Dead-letter exchange: `tomato.dispatch.dlx`
- Dead-letter queue: `tomato.dispatch.dead`

The publisher uses correlated confirms and mandatory returns. The outbox is
claimed in bounded batches using PostgreSQL `SKIP LOCKED`; failed publication
uses persistent exponential backoff, and pending/failed rows survive restarts.
Messages carry JSON `DispatchMessage` records and persistent delivery mode.
Redis connection failures during assignment are returned to the durable outbox
retry schedule before the Rabbit delivery is acknowledged. Other listener
failures make three total attempts before a confirmed republish to the durable
dead-letter queue. The main queue's existing durable declaration is unchanged
to avoid argument conflicts on brokers that already have it.

This is at-least-once delivery: a crash after broker confirmation but before
the PostgreSQL commit can redeliver. The consumer locks the order and exits
without creating another offer when it is already assigned or has an active
offer. PostgreSQL constraints provide a second guard.

Rider assignment uses Redis GEO's ascending distance results, excludes riders
whose location is older than 60 seconds or who are offline, then locks and
checks each PostgreSQL rider row for current availability and capacity. Only
one 30-second offer is active per order. Acceptance, rejection and expiry
serialize on the order row; expired offers are polled from PostgreSQL every
second and continue to the next eligible rider after restarts. A no-rider
result moves the outbox row back to a retryable state with capped backoff.
Rejection or an expired-offer response marks the same outbox row immediately
due; the next selection runs through the asynchronous publisher and consumer,
not in the HTTP request.

## Authentication and authorization

Supported roles:

- `CUSTOMER`
- `RESTAURANT`
- `RIDER`
- `ADMIN`

Public registration cannot create `ADMIN`.

JWT Bearer authentication is used for protected endpoints. Controllers and
services verify user identity and ownership rather than trusting client IDs.

## Order lifecycle

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> ACCEPTED: Restaurant owner accepts
    ACCEPTED --> READY: Restaurant owner completes preparation
    READY --> PICKED_UP: Assigned rider picks up
    PICKED_UP --> DELIVERED: Assigned rider delivers
    PLACED --> CANCELLED: Customer/restaurant cancels
    ACCEPTED --> CANCELLED: Restaurant cancels
    CANCELLED --> [*]
```

Invalid transitions return `409 INVALID_STATE_TRANSITION`.
An order can become READY before payment is confirmed, but it is not eligible
for dispatch until its payment status is `PAID`. A successful payment webhook
and the READY transition serialize on the order row; the outbox row is created
in the transaction that first observes both conditions.

## Payment webhook

`POST /api/payments/webhook` is public at the HTTP authentication layer and
authenticates providers with `X-Signature`. The header format is
`t={unix_timestamp},v1={hex_digest}`. The HMAC-SHA256 digest covers the exact
request bytes prefixed with `{timestamp}.`; the default accepted timestamp
window is five minutes. Configure `PAYMENT_WEBHOOK_SECRET` before using the
endpoint.

Supported success payload:

```json
{
  "eventId": "provider-event-id",
  "type": "payment.succeeded",
  "orderId": "order-uuid",
  "amount": 24.50
}
```

Only `payment.succeeded` changes order payment state. The service verifies the
order and exact amount, stores the provider event ID idempotently, marks the
order PAID, and creates or re-queues the existing dispatch outbox row when the
order is READY—all in one PostgreSQL transaction. Repeated matching event IDs
are acknowledged as duplicates; reuse with different order or amount data
returns a conflict. Other valid event types are acknowledged with status
`ignored`.

## Rider dispatch sequence

```mermaid
sequenceDiagram
    participant Restaurant as Restaurant Owner
    participant Provider as Payment Provider
    participant Webhook as Payment Webhook
    participant Order as Order Service
    participant DB as PostgreSQL
    participant Outbox as Dispatch Outbox
    participant Pub as Outbox Publisher
    participant MQ as RabbitMQ
    participant Consumer as Dispatch Consumer
    participant Redis as Redis GEO
    participant Rider as Rider

    Restaurant->>Order: Mark READY
    Order->>DB: Lock order and persist READY
    Provider->>Webhook: Signed payment.succeeded event
    Webhook->>Webhook: Verify exact raw-body HMAC and timestamp
    Webhook->>DB: Lock order; validate amount and persist event + PAID
    alt Order already READY
        Webhook->>Outbox: Insert or re-queue in same transaction
    else Payment confirmed before READY
        Order->>Outbox: Insert when READY transition commits
    end
    Pub->>Outbox: Claim due rows with SKIP LOCKED
    Pub->>DB: Publish only PAID, READY orders
    Pub->>MQ: Persistent JSON + correlation ID
    MQ-->>Pub: Confirm (or return/failure)
    Pub->>Outbox: Mark published only after confirm
    MQ->>Consumer: Deliver message asynchronously
    Consumer->>DB: Lock order; check active offer/assignment
    Consumer->>Redis: Search nearby riders by distance
    Redis-->>Consumer: Online and fresh rider IDs
    Consumer->>DB: Lock rider; check availability/capacity
    Consumer->>DB: Persist 30-second offer
    Rider->>DB: Accept or reject
    DB->>Outbox: Rejection/expired acceptance makes retry immediately due
    DB->>DB: Background expiry poll persists EXPIRED and continues
    Consumer->>Outbox: Schedule durable retry on Redis connection failure
    Consumer-->>MQ: Other failures retry; confirmed dead-letter after limit
```

## Project structure

```text
src/main/java/com/tomato/live/
├── auth/
├── user/
├── restaurant/
├── order/
├── payment/
├── rider/
├── dispatch/
├── common/
├── config/
└── TomatoLiveBackendApplication.java

src/main/resources/
├── application.yaml
├── application-dev.yml
├── application-audit.yml
└── db/migration/

docs/
├── DAY2_SWAGGER_TESTING_GUIDE.md
├── DAY2_ARCHITECTURE_EXPLANATION.md
├── DAY3_SWAGGER_TESTING_GUIDE.md
└── DAY3_ARCHITECTURE_EXPLANATION.md
```

## API documentation

Local Swagger URLs:

- `http://localhost:18082/swagger-ui/index.html`
- `http://localhost:18082/docs`
- `http://localhost:18082/v3/api-docs`

Manual workflows:
[Day 2](docs/DAY2_SWAGGER_TESTING_GUIDE.md) and
[Day 3](docs/DAY3_SWAGGER_TESTING_GUIDE.md).

The payment webhook is documented under the **Payments** tag; it does not use
JWT Bearer authentication, but every request must have a valid `X-Signature`.

## Local setup

### PostgreSQL 18.4

Create or use the local `tomato_live` database and a `tomato` application user.
The defaults are `localhost:5432/tomato_live` and user `tomato`; provide the
password through `DB_PASSWORD`. `DB_URL` and `DB_USERNAME` can override them.

```powershell
$env:DB_PASSWORD="<local-password>"
$env:JWT_SECRET="<at-least-32-random-characters>"
$env:PAYMENT_WEBHOOK_SECRET="<provider-webhook-secret>"
$env:SERVER_PORT="18082"
.\mvnw.cmd spring-boot:run
```

Docker is optional for PostgreSQL if PostgreSQL is already running locally.

### Redis

Redis configuration:

```powershell
$env:REDIS_HOST="localhost"
$env:REDIS_PORT="6379"
```

### RabbitMQ

RabbitMQ configuration:

```powershell
$env:RABBITMQ_HOST="localhost"
$env:RABBITMQ_PORT="5672"
$env:RABBITMQ_USERNAME="<configured-user>"
$env:RABBITMQ_PASSWORD="<password>"
$env:DISPATCH_ENABLED="true"
```

The broker must allow durable exchange/queue declaration. Enable
`DISPATCH_ENABLED=true` to start the listener; keep it false when testing only
the REST APIs. The outbox publisher continues to publish independently of the
listener flag.

## Environment variables

| Variable | Purpose |
|---|---|
| `SERVER_PORT` | Application port |
| `DB_URL` | PostgreSQL JDBC URL (default: local `tomato_live`) |
| `DB_USERNAME` | PostgreSQL user (default: `tomato`) |
| `DB_PASSWORD` | PostgreSQL password |
| `REDIS_HOST` | Redis host |
| `REDIS_PORT` | Redis port |
| `RABBITMQ_HOST` | RabbitMQ host |
| `RABBITMQ_PORT` | RabbitMQ AMQP port |
| `RABBITMQ_USERNAME` | RabbitMQ user |
| `RABBITMQ_PASSWORD` | RabbitMQ password |
| `DISPATCH_ENABLED` | Enable dispatch consumer |
| `DISPATCH_RADIUS_KM` | Rider search radius in kilometers (default: `10`) |
| `JWT_SECRET` | JWT signing secret |
| `JWT_EXPIRATION_MS` | JWT lifetime in milliseconds |
| `PAYMENT_WEBHOOK_SECRET` | HMAC secret used to verify payment provider webhooks |
| `PAYMENT_WEBHOOK_TIMESTAMP_TOLERANCE_SECONDS` | Allowed webhook timestamp age/future skew (default: `300`) |

## Database migrations

```powershell
.\mvnw.cmd "-Dflyway.url=jdbc:postgresql://localhost:5432/tomato_live" "-Dflyway.user=tomato" "-Dflyway.password=<password>" flyway:migrate
.\mvnw.cmd "-Dflyway.url=jdbc:postgresql://localhost:5432/tomato_live" "-Dflyway.user=tomato" "-Dflyway.password=<password>" flyway:validate
```

Never edit an applied migration. Add new versioned migrations.
Migration V6 adds the `payment_webhook_events` idempotency table; migrations
V1–V5 remain unchanged.

## Testing

Run non-Docker tests:

```powershell
.\mvnw.cmd "-Dtest=AuthServiceTest,JwtServiceTest,TomatoLiveBackendApplicationTests,RiderDomainTest,OrderStateTest" test
```

Run the focused payment and Day 3 dispatch tests (PostgreSQL-backed tests are
skipped automatically when Docker is unavailable):

```powershell
.\mvnw.cmd "-Dtest=PaymentWebhookSignatureVerifierTest,PaymentWebhookServiceTest,PaymentWebhookPostgresTest,OrderPaymentDispatchGateTest,DispatchOutboxPublisherTest,DispatchConsumerTest,RiderOfferDispatchTest,RiderDispatchConcurrencyPostgresTest" test
```

With Docker available, run the full Testcontainers suite:

```powershell
.\mvnw.cmd test
```

## Known limitations

- Redis runtime assignment requires Redis; an unavailable Redis service prevents rider location discovery.
- The local RabbitMQ connection, durable topology, and dispatch delivery were verified; NACK/return and DLQ failure-path tests require Docker/Testcontainers.
- PostgreSQL row-lock concurrency tests require Docker/Testcontainers.
- Payment collection, provider-specific payment initiation, refunds and reconciliation are not implemented.
- Live tracking and AI support are not implemented.
- Rider capacity updates have no dedicated management API yet.
- Dispatch is triggered by READY orders; payment processing is not implemented and does not gate this Day 3 flow.

## Future roadmap

- Payment webhook verification
- Live delivery tracking
- Production Redis health and monitoring
- Rider acceptance API testing at scale
- SSE or WebSocket tracking
- AI customer support using order data
