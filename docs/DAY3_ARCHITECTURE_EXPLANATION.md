# Day 3 — Asynchronous Dispatch Architecture

## Scope

Day 3 connects the existing order, outbox, RabbitMQ, Redis GEO and rider-offer
modules. It does not add payment processing, tracking, AI support or hosting.
PostgreSQL remains authoritative for orders, rider eligibility, offers and
dispatch retry state. Redis is used to find fresh nearby rider candidates.

## RabbitMQ topology

| Element | Name | Durability / purpose |
|---|---|---|
| Direct exchange | `tomato.dispatch` | Durable dispatch exchange |
| Routing key | `order.ready` | READY-order dispatch event |
| Queue | `tomato.dispatch.ready` | Durable work queue |
| Dead-letter exchange | `tomato.dispatch.dlx` | Durable destination for rejected messages |
| Dead-letter queue | `tomato.dispatch.dead` | Durable queue for messages that exhaust listener retries |
| Dead-letter routing key | `order.ready.dead` | Routes failed dispatch messages to the DLQ |

The outbox publisher sends a typed `DispatchMessage` as JSON with persistent
delivery mode. Correlated publisher confirms are enabled, mandatory publishing
is used, and returned messages are treated as failed publishes. An outbox row
is marked `PUBLISHED` only after a positive confirm and no return.

The listener uses Spring AMQP automatic acknowledgement: successful listener
completion acknowledges the delivery. A Redis connection failure is recorded
as a retryable outbox state before the delivery is acknowledged, so rider
discovery resumes after Redis recovers. Other listener failures enter the
retry interceptor; recovery acknowledges only after its confirmed dead-letter
republish succeeds.

The listener is enabled with `DISPATCH_ENABLED=true`. Listener exceptions are
attempted up to three times total (the initial attempt and two retries) with
exponential intervals. After the configured attempts,
`RepublishMessageRecovererWithConfirms` republishes the original message to the
durable DLQ using correlated confirms. The original delivery is acknowledged
only after this recovery succeeds; if recovery publication fails, the original
delivery is requeued. Invalid messages and repeated processing failures
therefore remain available for investigation and manual redrive rather than
being silently discarded. The existing main queue declaration is unchanged.

## Transactional outbox and recovery

When a restaurant marks an accepted order READY, `OrderService` stores the
READY transition and one dispatch outbox row in the same PostgreSQL
transaction. Payment is not implemented, so payment status does not gate this
Day 3 dispatch flow.

The scheduled publisher claims a bounded batch of due `PENDING` or `FAILED`
rows with `FOR UPDATE SKIP LOCKED`. It keeps the row locks until each broker
confirm is received, preventing concurrent application instances from
publishing the same due row simultaneously. A negative confirm, return,
timeout, or send exception changes the row to `FAILED` with a capped
exponential retry time. A process restart rolls back uncommitted claims; the
row remains pending or becomes eligible again.

There is an unavoidable at-least-once window if RabbitMQ confirms a message
but the application crashes before the database transaction commits. A
redelivered event is safe: assignment checks the order's current state and
active offer under a PostgreSQL row lock, and V5 adds a partial unique index
that permits only one `OFFERED` row per order.

If no eligible rider is found, the outbox row is moved back to `FAILED` with
backoff so a later retry can discover riders who have come online. The delay
grows exponentially and is capped at five minutes. The publisher's retry
state is PostgreSQL-backed and survives restarts.

A Redis connection failure during rider lookup also moves the order's outbox
row to `FAILED` before the Rabbit delivery is acknowledged. If the retry
cannot be persisted, the exception is allowed to reach the listener retry and
dead-letter recovery path.

Rider rejection and acceptance of an expired offer do not perform a new
Redis search in the HTTP request. They make the existing outbox row immediately
due in the same transaction as the offer state change; the publisher and
consumer perform the next rider selection asynchronously.

## Asynchronous execution

`OrderService.markReady` only commits the order and outbox row; it does not
wait for RabbitMQ, query Redis, or search for riders. The scheduler publishes
outbox events. A separate `@RabbitListener` consumes the JSON message on a
Rabbit listener thread and invokes rider assignment. The REST request thread
does not perform dispatch.

## Rider selection and offer progression

1. Lock the order row and verify it is READY and not already assigned.
2. Expire any overdue offers for the order and stop if a non-expired offer is
   already active.
3. Query Redis GEO within the configured `DISPATCH_RADIUS_KM` (default 10 km).
   Redis returns candidates in ascending distance order.
4. Exclude candidates whose Redis availability is not ONLINE or whose Redis
   last-seen timestamp is older than 60 seconds.
5. Lock each candidate's PostgreSQL rider row and re-check online status,
   PostgreSQL last-seen time and current capacity. Skip riders already offered
   this order.
6. Persist the first eligible rider's offer with a 30-second expiry.
7. On rejection or expiration, serialize on the order row and offer the order
   to the next eligible rider. On acceptance, stop and assign the rider.

`GET /api/riders/{riderId}/offers` remains unchanged and returns:

```json
{
  "offers": [
    {
      "offer_id": "00000000-0000-0000-0000-000000000000",
      "order_id": "00000000-0000-0000-0000-000000000001"
    }
  ]
}
```

The example UUIDs are placeholders.

## Concurrency and consistency

- Assignment, acceptance, rejection and expiry lock the order before locking
  its offer. Acceptance then locks the rider. This serializes competing
  workers for one order and keeps lock order consistent.
- The rider row lock protects two orders competing for the same rider's last
  capacity slot. Capacity is rechecked while locked; the V4 check constraint
  prevents `active_delivery_count` from exceeding capacity.
- `assigned_rider_id`, the V4 unique accepted-offer index, and the V5 unique
  active-offer index protect order assignment in PostgreSQL.
- The order/rider/offer write is in one transaction. A uniqueness or capacity
  failure rolls it back.
- The expiry worker reads indexed, overdue offer IDs and re-checks each offer
  after acquiring the order and offer locks. It runs every second; persisted
  `expires_at` values make expiry recoverable after restarts.
- If acceptance arrives after expiry, the service persists the `EXPIRED`
  state, starts the next assignment attempt and still returns HTTP 409.

## V5 migration

V5 adds the partial unique index for active offers and an index for due
outbox rows. Before creating the active-offer index, it retains the newest
currently offered row for each order and changes any older duplicate active
offers to `EXPIRED`. This is a one-time cleanup of conflicting pre-Day-3
state; no V1–V4 migration is changed.

## Verification boundaries

Mockito tests cover message conversion/delegation, publisher confirm handling,
redelivery guards and no-rider retry scheduling. A PostgreSQL Testcontainers
test exercises rider capacity row locking and the active-offer unique index.
The Docker-gated PostgreSQL concurrency and RabbitMQ failure-path tests were
skipped because Docker was unavailable. The latest local audit did verify
RabbitMQ 4.4.2 connectivity, durable dispatch topology, a confirmed
publish/consume cycle, and durable outbox retry after Redis connection failure.
Redis GEO ranking and rider assignment remain unverified because Redis was
unavailable; unit tests do not claim to prove those behaviors.
