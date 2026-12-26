# Tomato Live Backend

**Tomato Live** is a modular-monolith Spring Boot backend for restaurant ordering, payment-gated asynchronous rider dispatch, and live delivery tracking.

- **Live Base URL:** `https://tomato-live-backend-qeum.onrender.com`
- **Swagger / OpenAPI UI:** `https://tomato-live-backend-qeum.onrender.com/docs`
- **OpenAPI JSON:** `https://tomato-live-backend-qeum.onrender.com/v3/api-docs`
- **Health Check:** `https://tomato-live-backend-qeum.onrender.com/actuator/health`

---

## 1. Project Overview & Problem Statement

Tomato Live models a city-scale food delivery backend designed around approximately 50,000 orders/day in a single city (architecture target; not yet load-benchmarked). When a restaurant marks a paid order `READY`, the backend dispatches it asynchronously via a transactional outbox and RabbitMQ to the nearest eligible online rider within a configured radius, enforcing:

- Zero double assignment (no order assigned to two riders)
- Strict rider delivery capacity limits
- 30-second offer expiry with automatic retry/re-offer
- High-frequency rider GPS ingestion via Redis GEO with 60-second offline detection
- Live customer tracking via Server-Sent Events (SSE) with Haversine-based ETA
- HMAC-SHA256 signed, replay-protected, idempotent payment webhooks
- Grounded, read-only, owner-scoped AI customer support with deterministic fallback

---

## 2. Technology Stack

| Layer | Technology |
|---|---|
| Language & Runtime | Java 21 |
| Framework | Spring Boot 4.2.1 (Modular Monolith) |
| Database & Migrations | PostgreSQL 18, Spring Data JPA, Flyway (V1–V8) |
| Geospatial Cache | Redis 8 (Redis GEO + location timestamps) |
| Message Broker | RabbitMQ 4 (Spring AMQP, durable queues + DLQ) |
| Security | Spring Security, JWT (JJWT 0.12.6), BCrypt |
| Realtime Streaming | Server-Sent Events (SSE) via `SseEmitter` |
| API Docs | SpringDoc OpenAPI 3.0.1 (`/docs`, `/v3/api-docs`) |
| Testing | JUnit 5, Mockito, Testcontainers (PostgreSQL, Redis, RabbitMQ) |
| Containerization | Multi-stage Docker (`maven:3.9-eclipse-temurin-21` → `eclipse-temurin:21-jre-alpine`) |

---

## 3. Architecture Diagram

```mermaid
flowchart LR
    Customer["Customer"]
    Owner["Restaurant Owner"]
    Rider["Rider"]
    Evaluator["Evaluator / Swagger"]

    subgraph App["Spring Boot Modular Monolith"]
        Security["Spring Security + JWT"]
        Auth["Auth Module"]
        Restaurants["Restaurant & Menu"]
        Orders["Order Lifecycle"]
        Payments["Payment Webhook"]
        Outbox["Dispatch Outbox"]
        Publisher["Outbox Publisher"]
        Consumer["Dispatch Consumer"]
        Riders["Rider Offers & Location"]
        Tracking["Tracking, ETA & SSE"]
        Support["AI Customer Support"]
        Eval["Eval Actors API"]
    end

    PG["PostgreSQL 18"]
    Redis["Redis GEO"]
    MQ["RabbitMQ"]
    DLQ["Dead-Letter Queue"]
    AI["OpenAI-compatible / Ollama"]

    Customer --> Security
    Owner --> Security
    Rider --> Security
    Evaluator --> Security

    Security --> Auth
    Security --> Restaurants
    Security --> Orders
    Security --> Payments
    Security --> Riders
    Security --> Tracking
    Security --> Support
    Security --> Eval

    Auth --> PG
    Restaurants --> PG
    Orders --> PG
    Payments --> PG
    Eval --> PG
    Outbox --> PG

    Orders -->|READY + PAID creates outbox row| Outbox
    Payments -->|PAID + READY creates outbox row| Outbox
    Publisher -->|Claim with SKIP LOCKED| Outbox
    Publisher -->|Persistent JSON + confirm| MQ
    MQ --> Consumer
    Consumer -.->|Failures after retry limit| DLQ
    Consumer --> Riders
    Riders --> Redis
    Riders --> PG
    Orders -->|After-commit status event| Tracking
    Riders -->|Location event| Tracking
    Tracking --> Redis
    Support -->|Read-only owner-scoped context| PG
    Support -->|Fresh ETA only, no raw coords| Tracking
    Support -.->|When SUPPORT_AI_ENABLED=true| AI
```

---

## 4. Authentication & JWT Role-Based Authorization

```mermaid
sequenceDiagram
    participant Client as Client
    participant Auth as AuthController
    participant DB as PostgreSQL
    participant API as Protected API

    Client->>Auth: POST /api/auth/register or /login
    Auth->>DB: Verify or persist BCrypt user
    DB-->>Auth: User with Role
    Auth-->>Client: AuthResponse with JWT token
    Client->>API: Request with Authorization Bearer token
    API->>API: JwtAuthenticationFilter validates token and role
    API-->>Client: Authorized response or 401/403 ApiError
```

- **Public endpoints:** `/api/auth/**`, `/api/payments/webhook`, `/api/eval/actors` *(404 when `EVAL_ENABLED=false`)*, `/docs`, `/swagger-ui/**`, `/v3/api-docs/**`, `/actuator/health/**`, and `GET /api/restaurants`, `GET /api/restaurants/{id}`, `GET /api/restaurants/{id}/menu`.
- **Roles:** `CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN` (public registration cannot create `ADMIN`).
- **Errors:** Consistent `ApiError` JSON payload (`timestamp`, `status`, `error`, `message`, `path`).

### Register & Login (`curl`)

```bash
BASE_URL="https://tomato-live-backend-qeum.onrender.com"

# Register a customer
curl -X POST "$BASE_URL/api/auth/register" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Alice",
    "email": "alice@example.com",
    "password": "StrongPassword123!",
    "role": "CUSTOMER"
  }'

# Login and receive JWT
curl -X POST "$BASE_URL/api/auth/login" \
  -H "Content-Type: application/json" \
  -d '{
    "email": "alice@example.com",
    "password": "StrongPassword123!"
  }'
```

---

## 5. Order Lifecycle & Idempotency

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> ACCEPTED: Restaurant accepts
    ACCEPTED --> READY: Restaurant marks ready
    READY --> PICKED_UP: Assigned rider picks up
    PICKED_UP --> DELIVERED: Assigned rider delivers
    PLACED --> CANCELLED: Customer or restaurant cancels
    ACCEPTED --> CANCELLED: Restaurant cancels
    CANCELLED --> [*]
```

- **Idempotent order creation:** `POST /api/orders` requires an `Idempotency-Key` header. Reusing the same key with the same payload returns the existing order without duplication; reusing it with a different payload returns `409 Conflict`.
- **Server-side pricing:** Totals are calculated exclusively from persisted `MenuItem` prices.
- **Response contract:** `OrderResponse` returns `{ "id", "status", "total" }`.
- **Invalid transitions:** Return `409 INVALID_STATE_TRANSITION`.

---

## 6. Rider Location & Redis GEO

- **Endpoints:** `POST /api/riders/location` and evaluator alias `POST /api/riders/{riderId}/location`
- **Storage:** GPS pings (~every 5s) are stored in **Redis GEO** along with a `lastUpdatedAt` timestamp, avoiding heavy PostgreSQL writes on every ping.
- **Offline detection:** Riders silent for **60 seconds** are excluded from nearby dispatch queries and marked offline by `RedisRiderLocationStore.markOfflineIfStale()`.
- **Cross-rider guard:** The `/{riderId}/location` alias verifies that `riderId` belongs to the authenticated rider.

---

## 7. Asynchronous Dispatch, RabbitMQ & Concurrency

```mermaid
sequenceDiagram
    participant Restaurant as Restaurant Owner
    participant Payment as Payment Webhook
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
    Payment->>DB: Verify HMAC, persist PAID
    DB->>Outbox: Insert outbox row when READY and PAID
    Pub->>Outbox: Claim due rows with SKIP LOCKED
    Pub->>MQ: Publish persistent JSON with correlation ID
    MQ-->>Pub: Broker confirm
    MQ->>Consumer: Deliver message asynchronously
    Consumer->>Redis: Find nearby fresh ONLINE riders
    Redis-->>Consumer: Distance-ranked rider IDs
    Consumer->>DB: Lock order and rider, create 30s offer
    Rider->>DB: Accept or reject offer
    DB->>Outbox: Rejection or expiry queues immediate retry
```

- **Double-assignment prevention:** `RiderOfferService` locks both `Order` and `Rider` rows with PostgreSQL pessimistic write locks (`findWithLockById`), verifies `order.getAssignedRiderId() == null`, enforces a single active `OFFERED` row per order, and checks `rider.hasCapacity()` inside the same transaction.
- **30-second offer timeout:** If a rider accepts after `expiresAt`, the offer is marked `EXPIRED` (`noRollbackFor = OfferExpiredException.class`), an immediate outbox retry is scheduled, and `OfferExpiredException` is thrown. A background `@Scheduled(fixedDelay = 1000)` job (`expireOffers()`) sweeps expired offers automatically.

---

## 8. Payment Webhook & HMAC-SHA256 Verification

- **Endpoint:** `POST /api/payments/webhook`
- **Header:** `X-Signature: t=<unix_seconds>,v1=<hex_hmac_sha256>`
- **Signed payload:** `<t>.<exact_raw_request_body>` using `PAYMENT_WEBHOOK_SECRET`
- **Protections:** Constant-time signature comparison, replay-window timestamp check (`PAYMENT_WEBHOOK_TIMESTAMP_TOLERANCE_SECONDS`, default `300s`), exact order-amount validation, and event-ID idempotency via `payment_webhook_events`.
- **Example payload:**

```json
{
  "id": "evt_test_001",
  "type": "payment.succeeded",
  "data": {
    "order_id": "<ORDER_ID>",
    "amount": 250.00
  }
}
```

---

## 9. Live Order Tracking (SSE) & ETA

```mermaid
sequenceDiagram
    participant Customer as Customer
    participant API as OrderController
    participant Hub as OrderTrackingEventService
    participant Redis as Redis GEO

    Customer->>API: GET /api/orders/{id}/track
    API->>Redis: Load initial snapshot and fresh ETA
    API-->>Customer: Initial SSE snapshot event
    Hub-->>Customer: Status and assigned rider updates
    Hub-->>Customer: Live rider location updates
```

- **REST snapshot:** `GET /api/orders/{orderId}/tracking`
- **SSE stream:** `GET /api/orders/{orderId}/tracking/stream` and evaluator alias `GET /api/orders/{orderId}/track`
- **ETA calculation:** `EtaCalculator` computes straight-line **Haversine distance** divided by configurable average rider speed (`AVERAGE_RIDER_SPEED_KMH`, default `20 km/h`). Estimates are returned only when rider coordinates are fresh; stale/missing locations return no ETA rather than inventing one.

---

## 10. AI Customer Support

- **Endpoints:** `POST /api/support/chat` and evaluator alias `POST /api/support/ask` (`CUSTOMER` role required)
- **Grounding model:** Uses **server-side context-injection grounding** (NOT native LLM-initiated tool calling). `SupportContextService` executes `@Transactional(readOnly = true)` queries scoped strictly to `customerId` and passes authorized JSON facts (order status, payment status, menu items, tracking state, and fresh ETA—never raw coordinates or secrets) to the LLM.
- **Provider configuration:** Supports any OpenAI-compatible `/chat/completions` endpoint (including local Ollama with `qwen2.5:3b` at `http://localhost:11434/v1`).
- **Local fallback & delay classification:** When `SUPPORT_AI_ENABLED=false` (recommended on Render unless a public LLM endpoint is configured) or when the provider fails/times out, `SupportService` returns `mode: "LOCAL_FALLBACK"` with `fallbackReason` (`AI_DISABLED` or `PROVIDER_UNAVAILABLE`) and classifies delay questions strictly from backend evidence: `PAYMENT_NOT_CONFIRMED`, `RESTAURANT_PREPARING`, `NO_RIDER_ASSIGNED`, `STALE_LOCATION`, `TRACKING_UNAVAILABLE`, `NOT_APPLICABLE`, or `UNKNOWN`.

---

## 11. Complete API Endpoint Reference

| Method | Path | Auth / Role | Description |
|---|---|---|---|
| `POST` | `/api/auth/register` | Public | Register `CUSTOMER`, `RESTAURANT`, or `RIDER` |
| `POST` | `/api/auth/login` | Public | Authenticate and receive JWT |
| `POST` | `/api/restaurants` | `RESTAURANT` | Create restaurant |
| `GET` | `/api/restaurants` | Public | Browse available restaurants |
| `GET` | `/api/restaurants/{id}` | Public | Get restaurant details |
| `PUT` | `/api/restaurants/{id}` | `RESTAURANT` | Update owned restaurant |
| `POST` | `/api/restaurants/{id}/menu` | `RESTAURANT` | Add menu item |
| `GET` | `/api/restaurants/{id}/menu` | Public | View available menu items |
| `PUT` | `/api/restaurants/{id}/menu/{itemId}` | `RESTAURANT` | Update menu item |
| `POST` | `/api/orders` | `CUSTOMER` | Create order (`Idempotency-Key` required) |
| `GET` | `/api/orders` | `CUSTOMER` | List customer's orders |
| `GET` | `/api/orders/{orderId}` | Authenticated owner/authorized | Get order details |
| `POST` | `/api/orders/{orderId}/status` | Role-checked | Evaluator alias (`ACCEPTED`, `READY`, `PICKED_UP`, `DELIVERED`, `CANCELLED`) |
| `POST` | `/api/orders/{orderId}/accept` | `RESTAURANT` | Accept order |
| `POST` | `/api/orders/{orderId}/ready` | `RESTAURANT` | Mark order ready |
| `POST` | `/api/orders/{orderId}/picked-up` | Assigned `RIDER` | Mark order picked up |
| `POST` | `/api/orders/{orderId}/delivered` | Assigned `RIDER` | Mark order delivered |
| `POST` | `/api/orders/{orderId}/cancel` | `CUSTOMER` | Cancel placed order |
| `POST` | `/api/orders/{orderId}/restaurant-cancel` | `RESTAURANT` | Cancel placed/accepted order |
| `GET` | `/api/orders/{orderId}/tracking` | Owner/authorized | Tracking snapshot + ETA |
| `GET` | `/api/orders/{orderId}/tracking/stream` | Owner/authorized | Live SSE tracking stream |
| `GET` | `/api/orders/{orderId}/track` | Owner/authorized | Evaluator SSE alias |
| `GET` | `/api/riders/me` | `RIDER` | Get/create rider profile |
| `PUT` | `/api/riders/availability` | `RIDER` | Update availability |
| `POST` | `/api/riders/location` | `RIDER` | Update rider GPS location |
| `POST` | `/api/riders/{riderId}/location` | Matching `RIDER` | Evaluator GPS alias |
| `GET` | `/api/riders/{riderId}/offers` | Matching `RIDER` | Returns `{"offers":[{"offer_id","order_id"}]}` |
| `POST` | `/api/riders/offers/{offerId}/accept` | `RIDER` | Accept offer |
| `POST` | `/api/riders/{riderId}/offers/{offerId}/accept` | Matching `RIDER` | Evaluator accept alias |
| `POST` | `/api/riders/offers/{offerId}/reject` | `RIDER` | Reject offer |
| `POST` | `/api/payments/webhook` | HMAC signature | Signed payment provider webhook |
| `POST` | `/api/support/chat` | `CUSTOMER` | AI customer support |
| `POST` | `/api/support/ask` | `CUSTOMER` | Evaluator AI support alias |
| `POST` | `/api/eval/actors` | Public when `EVAL_ENABLED=true` | Seed evaluation riders, restaurants & customers |

---

## 12. Evaluation Instructions

When `EVAL_ENABLED=true`:

```bash
curl -X POST "https://tomato-live-backend-qeum.onrender.com/api/eval/actors" \
  -H "Content-Type: application/json" \
  -d '{
    "riders": 5,
    "restaurants": 2,
    "customers": 5,
    "near": { "lat": 17.3850, "lng": 78.4867 },
    "rider_capacity": 2
  }'
```

Returns seeded `riders`, `restaurants` (with a default menu item), and `customers`, each with its ID and usable JWT `token`.

---

## 13. Local Setup & Docker Compose

```powershell
# 1. Start PostgreSQL 18, Redis 8, and RabbitMQ 4
docker compose up -d

# 2. Optional: confirm local Ollama model for AI support
ollama list   # qwen2.5:3b

# 3. Copy .env.example to .env, set required values, and run
.\mvnw.cmd spring-boot:run
```

---

## 14. Environment Variables Reference

| Variable | Description | Example / Default |
|---|---|---|
| `SERVER_PORT` / `PORT` | HTTP bind port (`PORT` used by Render) | `8080` |
| `DB_URL` | PostgreSQL JDBC URL | `jdbc:postgresql://localhost:5432/tomato_live` |
| `DB_USERNAME` | PostgreSQL username | `tomato` |
| `DB_PASSWORD` | PostgreSQL password | `replace-me` |
| `REDIS_HOST` | Redis hostname | `localhost` |
| `REDIS_PORT` | Redis port | `6379` |
| `REDIS_PASSWORD` | Redis password (optional) | *(empty)* |
| `RABBITMQ_HOST` | RabbitMQ hostname | `localhost` |
| `RABBITMQ_PORT` | RabbitMQ port | `5672` |
| `RABBITMQ_USERNAME` | RabbitMQ username | `tomato` |
| `RABBITMQ_PASSWORD` | RabbitMQ password | `replace-me` |
| `JWT_SECRET` | HMAC key for JWT (32+ random chars) | `replace-with-32-random-chars` |
| `JWT_EXPIRATION_MS` | JWT lifetime in milliseconds | `3600000` |
| `PAYMENT_WEBHOOK_SECRET` | HMAC-SHA256 webhook signing secret | `whsec_aiopen_r2_test` |
| `PAYMENT_WEBHOOK_TIMESTAMP_TOLERANCE_SECONDS` | Replay window in seconds | `300` |
| `DISPATCH_ENABLED` | Enable RabbitMQ dispatch consumer/publisher | `true` / `false` |
| `DISPATCH_RADIUS_KM` | Nearby rider search radius in km | `10` |
| `AVERAGE_RIDER_SPEED_KMH` | Speed used for Haversine ETA | `20` |
| `EVAL_ENABLED` | Enable `POST /api/eval/actors` | `false` (`true` for eval) |
| `SUPPORT_AI_ENABLED` | Enable OpenAI-compatible/Ollama client | `false` |
| `SUPPORT_AI_BASE_URL` | OpenAI-compatible base URL | `http://localhost:11434/v1` |
| `SUPPORT_AI_MODEL` | Model name | `qwen2.5:3b` |
| `SUPPORT_AI_API_KEY` | Optional bearer key for provider | *(empty)* |
| `SUPPORT_AI_CONNECT_TIMEOUT` | HTTP connect timeout | `2s` |
| `SUPPORT_AI_RESPONSE_TIMEOUT` | HTTP read timeout | `15s` |

---

## 15. Render Deployment

The repository root includes a multi-stage [Dockerfile](Dockerfile) (`maven:3.9-eclipse-temurin-21` → `eclipse-temurin:21-jre-alpine`, non-root user) that binds `-Dserver.port=${PORT:-8080}`.

- **Live URL:** `https://tomato-live-backend-qeum.onrender.com`
- **Swagger UI:** `https://tomato-live-backend-qeum.onrender.com/docs`
- **Health Check Path:** `/actuator/health`
- **Production note:** Localhost Ollama is **not** reachable from Render; keep `SUPPORT_AI_ENABLED=false` unless you configure an external OpenAI-compatible endpoint.

---

## 16. Testing & Verification

```powershell
# Run full unit + Testcontainers integration suite (Docker required)
$env:DOCKER_HOST = "npipe:////./pipe/dockerDesktopLinuxEngine"
.\mvnw.cmd clean verify
```

**Latest verified run:** `Tests run: 88, Failures: 0, Errors: 0, Skipped: 0` — **`BUILD SUCCESS`** (includes PostgreSQL, Redis, and RabbitMQ Testcontainers integration tests, plus a real local Ollama `qwen2.5:3b` `/v1/chat/completions` smoke test).

---

## 17. Known Limitations & Unimplemented Features

- **50,000 orders/day benchmark:** Not yet load-tested; throughput/latency numbers are not claimed.
- **Native LLM tool calling:** Phase 6 uses server-side context-injection grounding instead of LLM-initiated function calls.
- **Unimplemented bonus / good-to-have items:** Batching 2 orders per rider, surge-aware dispatch, API rate limiting, and the standalone 200-order/100-rider simulator script are not implemented.
