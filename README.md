# Tomato Live Backend

Tomato Live is a modular-monolith Spring Boot backend for food ordering,
payment-gated rider dispatch and live delivery tracking. It supports JWT
authentication, restaurant and menu management, customer orders, rider
availability and GPS ingestion, Redis GEO location storage, customer tracking
and ETA, SSE updates, signed payment webhooks and RabbitMQ dispatch.

## Current implementation status

| Area | Status |
|---|---|
| Authentication and JWT | Implemented |
| Restaurant and menu management | Implemented |
| Customer order creation and history | Implemented |
| Order lifecycle and cancellation | Implemented |
| Rider profile and availability | Implemented |
| Redis rider location abstraction | GEO discovery, latest coordinates, timestamped freshness and 60-second offline handling implemented |
| RabbitMQ dispatch and transactional outbox | Durable topology, asynchronous publish/consume, nack/return and broker DLQ integration tests verified with Docker/Testcontainers |
| Rider offers and assignment | Distance-ranked offers, persisted expiry, single active offer and capacity locking verified with PostgreSQL Testcontainers |
| Payment webhooks | HMAC-SHA256 verification, replay-window validation, event idempotency, exact order-amount validation and transactional payment/outbox updates verified |
| Live tracking | Owner/authorized-role REST tracking, stage-aware ETA and asynchronous SSE updates implemented |
| AI customer support | Read-only, owner-scoped order context; configurable OpenAI-compatible provider is opt-in, with explicit local fallback and evidence-based delay classification |
| Evaluation API | `POST /api/eval/actors` implemented behind `app.eval.enabled=true` (`EVAL_ENABLED=true`) |
| Deployment | Ready for container/env-based deployment; not publicly deployed |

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
        Tracking["Order Tracking + ETA"]
        Support["Customer Support Module"]
        SSE["SSE Subscriber Hub"]
        Dispatch["Dispatch Module"]
        Outbox["Dispatch Outbox"]
        Publisher["Outbox Publisher"]
        Consumer["Background Dispatch Consumer"]
        Offers["Rider Offer + Assignment"]
    end

    PG["PostgreSQL 18<br/>Source of Truth"]
    Flyway["Flyway Migrations"]
    Redis["Redis GEO + Availability"]
    CustomerStream["Customer SSE Client"]
    Rabbit["RabbitMQ"]
    AiProvider["Configured OpenAI-compatible endpoint<br/>disabled by default"]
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

    Orders -->|READY + PAID creates or queues outbox row| Outbox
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
    Riders -->|Location events| Tracking
    Tracking --> Redis
    Orders -->|After-commit status events| SSE
    Tracking -->|Authorized snapshots| CustomerStream
    SSE -->|Status + rider location| CustomerStream
    Support -->|Owner-scoped, read-only context| PG
    Support -->|Fresh ETA only, no raw coordinates| Tracking
    Support -.->|Only when explicitly enabled| AiProvider
```

Legend:

- Solid PostgreSQL and application relationships are implemented.
- Redis and RabbitMQ require running services for full runtime verification.
- PostgreSQL is the source of truth; the concurrency test is Docker-gated.
- Rider GPS points and timestamps are held in Redis to avoid PostgreSQL writes
  for five-second GPS pings; order ownership, assignment and capacity remain
  in PostgreSQL.

### Synchronous REST flow

Registration, login, restaurant management, order creation, order retrieval,
state transitions and rider profile requests use synchronous Spring REST
controllers. The caller receives an HTTP response from the application.

### Asynchronous dispatch flow

When the order is both READY and PAID, the REST order/payment flow persists or
queues a dispatch outbox row in the same transaction. It does not search for
riders or call RabbitMQ in the request thread. `DispatchOutboxPublisher` claims due rows with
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
| `support` | Customer-only read-only order assistance and optional AI provider |
| `common` | Enums, exceptions and shared responses |
| `config` | Security and OpenAPI configuration |

## Database design

Flyway migrations are:

- V1: users, restaurants and initial orders
- V2: convert `request_hash` to `VARCHAR(64)`
- V3: menus, order items, lifecycle fields, riders, offers and outbox
- V4: assignment capacity and single accepted offer guards
- V5: one active offer per order and an index for due outbox work
- V6: payment webhook idempotency events
- V7: optional customer delivery coordinates for post-pickup ETA
- V8: payment webhook event types, preserving existing event records as successes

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
uses Redis for all GPS ping data. Pings are expected every 5 seconds and do
not update the PostgreSQL rider row:

| Key | Type | Member/value |
|---|---|---|
| `tomato:riders:geo` | GEO sorted set | Rider UUID mapped to longitude/latitude |
| `tomato:riders:coordinates` | Hash | Rider UUID mapped to exact `latitude,longitude` |
| `tomato:riders:availability` | Hash | Rider UUID mapped to `ONLINE` or `OFFLINE` |
| `tomato:riders:last-seen` | Sorted set | Rider UUID scored by last-update epoch milliseconds |

Riders are stale after 60 seconds. A scheduled task marks stale riders offline
in Redis and synchronizes only their availability in PostgreSQL. Nearby
dispatch uses Redis distance ordering, availability and timestamp, then locks
the PostgreSQL rider row to enforce persisted availability and capacity. The
last known location remains available to tracking with `locationFresh=false`
after it becomes stale.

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

Supported failure payload:

```json
{
  "eventId": "provider-failure-event-id",
  "type": "payment.failed",
  "orderId": "order-uuid",
  "amount": 24.50
}
```

`payment.succeeded` and `payment.failed` require an order ID and positive,
exact order amount, and their event IDs and types are persisted idempotently.
A success marks an eligible order PAID and creates or re-queues the dispatch
outbox row when the order is READY—all in one PostgreSQL transaction. A
failure marks a pending payment FAILED and never creates dispatch work. A late
failure cannot downgrade a PAID or REFUNDED order. Repeated matching event IDs
are acknowledged as duplicates; reuse with different type, order, or amount
returns a conflict. Other valid event types are acknowledged as `ignored`.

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
    Webhook->>DB: Lock order, validate amount and persist event + PAID
    alt Order already READY
        Webhook->>Outbox: Insert or re-queue in same transaction
    else Payment confirmed before READY
        Order->>Outbox: Insert when READY transition commits
    end
    Pub->>Outbox: Claim due rows with SKIP LOCKED
    Pub->>DB: Publish only PAID, READY orders
    Pub->>MQ: Persistent JSON + correlation ID
    MQ-->>Pub: Confirm or return failure
    Pub->>Outbox: Mark published only after confirm
    MQ->>Consumer: Deliver message asynchronously
    Consumer->>DB: Lock order and check active offer or assignment
    Consumer->>Redis: Search nearby riders by distance
    Redis-->>Consumer: Online and fresh rider IDs
    Consumer->>DB: Lock rider and check availability or capacity
    Consumer->>DB: Persist 30-second offer
    Rider->>DB: Accept or reject
    DB->>Outbox: Rejection or expired acceptance makes retry immediately due
    DB->>DB: Background expiry poll persists EXPIRED and continues
    Consumer->>Outbox: Schedule durable retry on Redis connection failure
    Consumer-->>MQ: Other failures retry, confirmed dead-letter after limit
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
├── support/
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
├── DAY3_ARCHITECTURE_EXPLANATION.md
├── DAY5_SWAGGER_TESTING_GUIDE.md
├── DAY5_ARCHITECTURE_EXPLANATION.md
└── DAY6_AI_SUPPORT_GUIDE.md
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
Day 5 tracking endpoints are under **Orders**:

- `GET /api/orders/{orderId}/tracking`
- `GET /api/orders/{orderId}/tracking/stream` (`text/event-stream`)

See [Day 5 architecture](docs/DAY5_ARCHITECTURE_EXPLANATION.md) and
[Day 5 Swagger testing](docs/DAY5_SWAGGER_TESTING_GUIDE.md).

Customer support is under **Customer Support**:

- `POST /api/support/chat` (JWT required; customers only)

When no order ID is supplied, the endpoint uses at most five recent orders
belonging to the authenticated customer. A specific order ID is resolved with
the same owner constraint; another customer's order returns `404`. AI is off
by default and the response identifies whether it used AI or the local
rule-based fallback. See the
[Day 6 AI support guide](docs/DAY6_AI_SUPPORT_GUIDE.md).

## Local setup

### PostgreSQL 18.4

Create or use the local `tomato_live` database and a `tomato` application user.
The defaults are `localhost:5432/tomato_live` and user `tomato`; provide the
password through `DB_PASSWORD`. `DB_URL` and `DB_USERNAME` can override them.

```powershell
$env:DB_PASSWORD="<local-password>"
$env:JWT_SECRET="<at-least-32-random-characters>"
$env:PAYMENT_WEBHOOK_SECRET="<provider-webhook-secret>"
$env:AVERAGE_RIDER_SPEED_KMH="20"
$env:SUPPORT_AI_ENABLED="false"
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
| `AVERAGE_RIDER_SPEED_KMH` | ETA speed assumption in km/h (default: `20`) |
| `JWT_SECRET` | JWT signing secret |
| `JWT_EXPIRATION_MS` | JWT lifetime in milliseconds |
| `PAYMENT_WEBHOOK_SECRET` | HMAC secret used to verify payment provider webhooks |
| `PAYMENT_WEBHOOK_TIMESTAMP_TOLERANCE_SECONDS` | Allowed webhook timestamp age/future skew (default: `300`) |
| `SUPPORT_AI_ENABLED` | Enable the configured OpenAI-compatible support provider (default: `false`) |
| `SUPPORT_AI_BASE_URL` | Provider base URL; default local endpoint `http://localhost:11434/v1` |
| `SUPPORT_AI_MODEL` | Provider model name |
| `SUPPORT_AI_API_KEY` | Optional provider key; do not commit or log it |
| `SUPPORT_AI_CONNECT_TIMEOUT` | Provider connection timeout (default: `2s`) |
| `SUPPORT_AI_RESPONSE_TIMEOUT` | Provider response timeout (default: `15s`) |

## Database migrations

```powershell
.\mvnw.cmd "-Dflyway.url=jdbc:postgresql://localhost:5432/tomato_live" "-Dflyway.user=tomato" "-Dflyway.password=<password>" flyway:migrate
.\mvnw.cmd "-Dflyway.url=jdbc:postgresql://localhost:5432/tomato_live" "-Dflyway.user=tomato" "-Dflyway.password=<password>" flyway:validate
```

Never edit an applied migration. Add new versioned migrations.
Migration V6 adds the `payment_webhook_events` idempotency table. Day 5 adds
V7 for optional delivery coordinates; V8 adds webhook event types.
Migrations V1–V7 remain unchanged.

## Testing

Run non-Docker tests:

```powershell
.\mvnw.cmd "-Dtest=AuthServiceTest,JwtServiceTest,TomatoLiveBackendApplicationTests,RiderDomainTest,OrderStateTest" test
```

Run the focused payment, dispatch and Day 5 tests (container-backed tests are
skipped automatically when Docker is unavailable):

```powershell
.\mvnw.cmd "-Dtest=PaymentWebhookSignatureVerifierTest,PaymentWebhookServiceTest,PaymentWebhookPostgresTest,OrderPaymentDispatchGateTest,DispatchOutboxPublisherTest,DispatchConsumerTest,RiderOfferDispatchTest,RiderDispatchConcurrencyPostgresTest,EtaCalculatorTest,OrderTrackingServiceTest,OrderTrackingEventServiceTest,RiderLocationIngestionTest,RedisRiderLocationStoreTest,RedisRiderLocationIntegrationTest" test
```

Run the customer-support, order-pricing, and OpenAPI tests:

```powershell
.\mvnw.cmd "-Dtest=SupportServiceTest,SupportContextServiceTest,OpenAiCompatibleSupportAiClientTest,OrderServiceTest,TomatoLiveBackendApplicationTests" test
```

With Docker available, run the full Testcontainers suite:

```powershell
.\mvnw.cmd clean test
.\mvnw.cmd clean verify
```

The PostgreSQL-backed `OrderIdempotencyPostgresTest` starts the full
application, including scheduled offer expiry. Testcontainers stops its
database after the class; leaving that Spring context cached allowed the
scheduler to query the stopped database (`SQLState 08006`). The test now marks
that context dirty after the class so Spring shuts the scheduler down before
the container is removed. Production scheduling remains enabled.

## Known limitations

- Redis runtime assignment requires Redis; an unavailable Redis service prevents rider location discovery.
- The local RabbitMQ connection, durable topology, and dispatch delivery were verified; NACK/return and DLQ failure-path tests require Docker/Testcontainers.
- PostgreSQL row-lock concurrency tests require Docker/Testcontainers.
- Provider-specific payment initiation, refunds and reconciliation are not implemented. The backend receives signed `payment.succeeded` and `payment.failed` webhooks but does not create a checkout/session with a payment provider.
- Customer delivery coordinates are optional for backwards-compatible order
  creation; a post-pickup ETA is unavailable when those coordinates are absent.
- Redis GEO integration tests are Docker-gated; the unit suite does not verify
  that a separately configured production Redis endpoint is healthy.
- SSE subscribers are held in process memory. Run one application instance or
  add a shared event relay before horizontal scaling.
- Support conversations are stateless and are not persisted. With AI enabled,
  the customer's question and minimized order/menu facts are sent to the
  configured provider. Use an approved local/private endpoint when this data
  must not leave your environment.
- Support AI is disabled by default. The built-in fallback reports available
  order/payment/ETA facts but is not a generative model.
- Rider capacity updates have no dedicated management API yet.
- Dispatch requires both a READY order and confirmed payment.

## Future roadmap

- Production Redis health and monitoring
- Rider acceptance API testing at scale
- Persisted support conversations, if product requirements later require them
