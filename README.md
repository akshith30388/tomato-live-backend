# Tomato Live Backend

Tomato Live is a modular-monolith Spring Boot backend for food ordering and
initial delivery dispatch. It supports JWT authentication, restaurant and menu
management, customer orders, order lifecycle transitions, rider availability,
Redis GEO location storage and RabbitMQ dispatch infrastructure.

## Current implementation status

| Area | Status |
|---|---|
| Authentication and JWT | Implemented |
| Restaurant and menu management | Implemented |
| Customer order creation and history | Implemented |
| Order lifecycle and cancellation | Implemented |
| Rider profile and availability | Implemented |
| Redis rider location abstraction | Implemented; Redis runtime required for testing |
| RabbitMQ dispatch outbox | Implemented; RabbitMQ runtime required for testing |
| Rider offers and assignment | Implemented; concurrency/runtime verification limited |
| Payment webhooks | Not implemented |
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

    Orders -->|Paid READY orders create outbox rows| Outbox
    Publisher -->|Poll pending/failed rows| Outbox
    Publisher -->|"Publish order.ready"| Rabbit
    Rabbit --> Queue
    Queue --> Consumer
    Consumer --> Offers
    Offers --> PG
    Offers --> Riders
    Riders --> Redis
    Redis -->|Nearby ONLINE rider IDs| Offers
```

Legend:

- Solid PostgreSQL and application relationships are implemented.
- Redis and RabbitMQ require a running external service for runtime verification.
- Flyway migration and PostgreSQL application startup are locally verified.

### Synchronous REST flow

Registration, login, restaurant management, order creation, order retrieval,
state transitions and rider profile requests use synchronous Spring REST
controllers. The caller receives an HTTP response from the application.

### Asynchronous dispatch flow

The REST order flow does not perform a final rider dispatch synchronously.
Eligible READY orders create dispatch outbox rows. `DispatchOutboxPublisher`
periodically publishes them to RabbitMQ. `DispatchConsumer` later runs rider
selection and offer creation. RabbitMQ availability is not required to start
the application, but dispatch publishing and consumption require RabbitMQ.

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
10-kilometer radius in the current implementation.

Redis runtime operations are not claimed verified unless Redis is running.

## RabbitMQ dispatch design

`DispatchRabbitConfig` defines:

- Exchange: `tomato.dispatch`
- Queue: `tomato.dispatch.ready`
- Routing key: `order.ready`

`DispatchOutbox` preserves dispatch work in PostgreSQL. The publisher polls
pending or retryable rows and marks successfully published entries.
`DispatchConsumer` is optional and enabled with `DISPATCH_ENABLED=true`.

This is the transactional-outbox pattern: REST transaction and broker
publication are kept consistent through a database work queue.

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

## Rider dispatch sequence

```mermaid
sequenceDiagram
    participant Restaurant as Restaurant Owner
    participant Order as Order Service
    participant DB as PostgreSQL
    participant Outbox as Dispatch Outbox
    participant Pub as Outbox Publisher
    participant MQ as RabbitMQ
    participant Consumer as Dispatch Consumer
    participant Redis as Redis GEO
    participant Rider as Rider

    Restaurant->>Order: Mark READY
    Order->>DB: Persist READY transition
    Order->>Outbox: Create dispatch row if paid
    Pub->>Outbox: Poll pending rows
    Pub->>MQ: Publish order.ready
    MQ->>Consumer: Deliver dispatch message
    Consumer->>Redis: Search nearby riders
    Redis-->>Consumer: Eligible rider IDs
    Consumer->>DB: Lock order/rider/offer
    Consumer->>DB: Create 30-second offer
    Rider->>Order: Accept or reject offer
```

## Project structure

```text
src/main/java/com/tomato/live/
├── auth/
├── user/
├── restaurant/
├── order/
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
└── DAY2_ARCHITECTURE_EXPLANATION.md
```

## API documentation

Local Swagger URLs:

- `http://localhost:18082/swagger-ui/index.html`
- `http://localhost:18082/docs`
- `http://localhost:18082/v3/api-docs`

The complete manual testing workflow is in
[docs/DAY2_SWAGGER_TESTING_GUIDE.md](docs/DAY2_SWAGGER_TESTING_GUIDE.md).

## Local setup

### PostgreSQL 18.4

Create or use the local `tomato_live` database and a `tomato` application user.
The existing `application.yaml` uses local defaults.

```powershell
$env:DB_URL="jdbc:postgresql://localhost:5432/tomato_live"
$env:DB_USERNAME="tomato"
$env:DB_PASSWORD="<local-password>"
$env:JWT_SECRET="<at-least-32-random-characters>"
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
$env:RABBITMQ_USERNAME="tomato"
$env:RABBITMQ_PASSWORD="<password>"
$env:DISPATCH_ENABLED="true"
```

Set `DISPATCH_ENABLED=false` or leave it unset to start without the consumer.
The outbox publisher may still attempt RabbitMQ publishing and record failures.

## Environment variables

| Variable | Purpose |
|---|---|
| `SERVER_PORT` | Application port |
| `DB_URL` | PostgreSQL JDBC URL |
| `DB_USERNAME` | PostgreSQL user |
| `DB_PASSWORD` | PostgreSQL password |
| `REDIS_HOST` | Redis host |
| `REDIS_PORT` | Redis port |
| `RABBITMQ_HOST` | RabbitMQ host |
| `RABBITMQ_PORT` | RabbitMQ AMQP port |
| `RABBITMQ_USERNAME` | RabbitMQ user |
| `RABBITMQ_PASSWORD` | RabbitMQ password |
| `DISPATCH_ENABLED` | Enable dispatch consumer |
| `JWT_SECRET` | JWT signing secret |
| `JWT_EXPIRATION_MS` | JWT lifetime in milliseconds |

## Database migrations

```powershell
.\mvnw.cmd "-Dflyway.url=jdbc:postgresql://localhost:5432/tomato_live" "-Dflyway.user=tomato" "-Dflyway.password=<password>" flyway:migrate
.\mvnw.cmd "-Dflyway.url=jdbc:postgresql://localhost:5432/tomato_live" "-Dflyway.user=tomato" "-Dflyway.password=<password>" flyway:validate
```

Never edit V1, V2 or V3 after they are applied. Add new versioned migrations.

## Testing

Run non-Docker tests:

```powershell
.\mvnw.cmd "-Dtest=AuthServiceTest,JwtServiceTest,TomatoLiveBackendApplicationTests,RiderDomainTest,OrderStateTest" test
```

Testcontainers requires Docker:

```powershell
.\mvnw.cmd test
```

## Known limitations

- Redis runtime was not verified without a running Redis instance.
- RabbitMQ runtime publishing and consumption were not verified without RabbitMQ.
- Testcontainers concurrency tests require Docker.
- Payment status has no payment-webhook implementation.
- Live tracking and AI support are not implemented.
- Rider capacity updates have no dedicated management API yet.
- Dispatch assignment is initialized only for READY and PAID order flows.

## Future roadmap

- Payment webhook verification
- Live delivery tracking
- Production Redis health and monitoring
- RabbitMQ dead-letter exchanges and full retry policies
- Rider acceptance API testing at scale
- SSE or WebSocket tracking
- AI customer support using order data
