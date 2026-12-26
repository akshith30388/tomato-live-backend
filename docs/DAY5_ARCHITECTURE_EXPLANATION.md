# Day 5 — Live Rider Location and Order Tracking

## Scope

Day 5 adds GPS ingestion, live order snapshots, stage-aware ETA and Server-Sent
Events (SSE) without changing the modular-monolith or the payment-gated
RabbitMQ dispatch flow. PostgreSQL remains the source of truth for order
ownership, lifecycle, rider assignment and capacity. Redis stores the latest
rider location and location-update timestamp.

```mermaid
flowchart LR
    Rider["Authenticated Rider App"]
    Customer["Customer / Authorized Subscriber"]

    subgraph App["Spring Boot Modular Monolith"]
        RiderApi["Rider Location REST API"]
        RedisStore["RiderLocationStore"]
        OrderApi["Order Tracking REST API"]
        Eta["Haversine ETA Calculator"]
        Sse["Async SSE Event Hub"]
        Orders["Order + Dispatch Services"]
        Auth["Spring Security + JWT"]
    end

    Redis[("Redis GEO + availability + last-seen")]
    DB[("PostgreSQL")]
    Rabbit["RabbitMQ"]

    Rider -->|POST location about every 5 seconds| Auth
    Auth --> RiderApi
    RiderApi --> RedisStore
    RedisStore --> Redis
    RiderApi -->|after-commit location event| Sse
    Orders -->|status/assignment events after commit| Sse
    Sse -->|authorized location and status events| Customer
    Customer -->|GET snapshot or SSE stream| Auth
    Auth --> OrderApi
    OrderApi --> DB
    OrderApi --> RedisStore
    OrderApi --> Eta
    Orders --> DB
    Orders --> Rabbit
```

## Rider location ingestion

`POST /api/riders/location` requires a JWT whose principal has role `RIDER`.
The rider identity comes from the authenticated principal and is never accepted
from the request body. Jakarta validation enforces latitude in `[-90, 90]` and
longitude in `[-180, 180]`.

The rider sends GPS pings every five seconds. Each ping overwrites the rider's
single member in Redis GEO and refreshes its timestamp in a sorted set. No
PostgreSQL rider save is made for a normal ping. If the rider profile has not
yet been created, it is created once on the first location request.

| Redis key | Redis type | Contents |
|---|---|---|
| `tomato:riders:geo` | GEO | Rider UUID member; Redis stores longitude then latitude |
| `tomato:riders:coordinates` | Hash | Rider UUID -> exact `latitude,longitude` decimal pair |
| `tomato:riders:availability` | Hash | Rider UUID -> `ONLINE` / `OFFLINE` |
| `tomato:riders:last-seen` | Sorted set | Rider UUID -> Unix epoch milliseconds |

The exact-coordinate hash is used for customer tracking. Redis GEO's
projection clamps latitudes outside its supported range for nearby candidate
search; the original validated GPS coordinate is retained unchanged.

Going online requires a location less than 60 seconds old. A scheduled task
checks stale scores every 15 seconds, marks stale riders offline in Redis, and
updates only the stale riders' PostgreSQL availability. The last location and
timestamp are retained so tracking can distinguish a stale location from a
missing location.

Redis GEO remains the dispatch candidate index. The dispatch consumer still
checks payment confirmation and order status before candidate selection,
serializes assignment on the order lock, rechecks persisted rider availability
and capacity under a rider lock, and relies on its existing uniqueness guards.
Redis freshness replaces the old PostgreSQL `last_seen_at` per-ping check;
payment gating, durable outbox retries, and rider capacity are unchanged.

## Customer tracking and authorization

`GET /api/orders/{orderId}/tracking` returns:

```json
{
  "orderId": "order-uuid",
  "status": "PICKED_UP",
  "assignedRiderId": "rider-uuid",
  "riderLatitude": 17.385,
  "riderLongitude": 78.4867,
  "lastLocationUpdate": "2026-12-26T05:55:00Z",
  "estimatedArrivalTime": "2026-12-26T06:08:15Z",
  "locationFresh": true
}
```

Both tracking endpoints require authentication and authorize against the
persisted order:

| Principal role | Access |
|---|---|
| `CUSTOMER` | Only the principal's own order |
| `RIDER` | Only an order assigned to the principal's rider profile |
| `RESTAURANT` | Only an order for a restaurant owned by the principal |
| `ADMIN` | Any order |

An unauthorized customer or rider receives `403 FORBIDDEN`. Unknown order IDs
receive `404 NOT_FOUND`. The SSE endpoint is authorized before an emitter is
created, so a subscriber cannot receive another customer's events.

An order without an assigned rider has null rider coordinates, timestamp and
ETA, and `locationFresh=false`. Missing Redis GEO/timestamp data is treated the
same way. A stale location remains present in the response but has
`locationFresh=false` and no ETA. Cancelled and delivered orders do not expose
the rider's current or last-known coordinates and have no ETA.

## ETA model

The ETA is an estimate, not a guarantee. It is straight-line distance divided
by a configurable average rider speed; traffic, road routing, preparation,
weather and rider behavior are not modeled.

For latitudes `lat1` and `lat2` and longitudes `lon1` and `lon2`, the
Haversine distance is:

```text
a = sin²((lat2-lat1)/2) + cos(lat1) cos(lat2) sin²((lon2-lon1)/2)
distance = 2 * 6371.0088 km * atan2(sqrt(a), sqrt(1-a))
ETA = current time + ceil(distance / averageSpeedKmPerHour * 3600) seconds
```

`AVERAGE_RIDER_SPEED_KMH` defaults to `20`; non-positive or non-finite values
prevent application startup.

| Order stage | ETA destination |
|---|---|
| `PLACED`, `ACCEPTED`, `READY` | Restaurant coordinates |
| `PICKED_UP` | Customer delivery coordinates |
| `CANCELLED`, `DELIVERED` | No ETA |

Delivery latitude and longitude are optional in `POST /api/orders` to preserve
existing clients. They must be supplied together, within geographic bounds,
for a post-pickup ETA. Migration V7 adds the nullable pair and range/pair
constraints. Migrations V1-V6 are not modified.

## SSE events and execution

`GET /api/orders/{orderId}/tracking/stream` returns `text/event-stream` and
first sends a `tracking` event containing the current snapshot. Subsequent
events have one of these names:

- `location`: assigned rider's latest coordinates, timestamp and freshness.
- `status`: order status and assigned rider ID.
- `heartbeat`: a 15-second keepalive for idle streams.

Order state and assignment events are published after the surrounding
PostgreSQL transaction commits. Rider GPS events are published after the
Redis write succeeds. The in-memory subscriber map is keyed by order ID.
Completion, timeout and error callbacks remove subscribers; send failures also
remove and complete the emitter. Status events for cancelled or delivered
orders complete the stream.

SSE sends are dispatched on a bounded `tracking-sse-` executor instead of the
request thread. If that queue is exhausted, the server logs a warning and the
event can be dropped; clients can reconnect and fetch a fresh snapshot. Since
the subscriber registry is process-local, multi-instance deployment requires
a shared event relay or sticky routing. SSE is one-way; no WebSocket or Kafka
infrastructure is introduced.

## Verification

```powershell
.\mvnw.cmd clean test
git diff --check
```

Unit tests cover coordinate validation, Redis write patterns, no per-ping
PostgreSQL save, stale/missing location, ETA stages, ownership, SSE delivery
and cleanup. Redis, PostgreSQL and RabbitMQ Testcontainers checks run when
Docker is available. The architecture does not claim external-service
verification when those containers are skipped.
