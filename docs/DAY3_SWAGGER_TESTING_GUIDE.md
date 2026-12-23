# Day 3 — Swagger Dispatch Testing Guide

Swagger exercises the existing REST endpoints. Dispatch itself is asynchronous:
the READY endpoint returns after PostgreSQL commits, while RabbitMQ and the
listener process the outbox event in the background.

## Prerequisites

1. Start PostgreSQL and apply/validate migrations.
2. Start Redis and RabbitMQ with the configured credentials.
3. Export configuration in PowerShell:

```powershell
$env:DB_URL="jdbc:postgresql://localhost:5432/tomato_live"
$env:DB_USERNAME="tomato"
$env:DB_PASSWORD="<local-password>"
$env:REDIS_HOST="localhost"
$env:REDIS_PORT="6379"
$env:RABBITMQ_HOST="localhost"
$env:RABBITMQ_PORT="5672"
$env:RABBITMQ_USERNAME="<configured-user>"
$env:RABBITMQ_PASSWORD="<configured-password>"
$env:DISPATCH_ENABLED="true"
$env:JWT_SECRET="<at-least-32-random-characters>"
$env:SERVER_PORT="18082"
.\mvnw.cmd spring-boot:run
```

Open `http://localhost:18082/docs` or
`http://localhost:18082/swagger-ui/index.html`. The OpenAPI JSON is at
`http://localhost:18082/v3/api-docs`.

## Prepare a dispatch

Use the existing Swagger auth endpoints to register/log in a customer,
restaurant owner and rider, then click **Authorize** and enter each JWT as a
Bearer token for the applicable requests.

1. As the rider, send a recent location:

   `POST /api/riders/location`

   ```json
   {
     "latitude": 17.385,
     "longitude": 78.4867
   }
   ```

2. As the same rider, set availability:

   `PUT /api/riders/availability`

   ```json
   {
     "availability": "ONLINE"
   }
   ```

   The rider must have a location ping within the prior 60 seconds when
   assignment runs. Redis is required for GEO discovery.

3. As the customer, create an order using the exact `CreateOrderRequest`
   schema shown by Swagger. Use a unique `Idempotency-Key`.
4. As the owning restaurant user, call:

   - `POST /api/orders/{orderId}/accept`
   - `POST /api/orders/{orderId}/ready`

   The second request inserts the dispatch outbox row in the same database
   transaction as the READY state. Payment status does not gate Day 3 dispatch;
   payment processing is not implemented.

5. Allow the scheduled publisher and Rabbit listener to process the event.
   Poll:

   `GET /api/riders/{riderId}/offers`

   The response shape remains:

   ```json
   {
     "offers": [
       {
         "offer_id": "<offer UUID>",
         "order_id": "<order UUID>"
       }
     ]
   }
   ```

6. As the offered rider, call either:

   - `POST /api/riders/offers/{offerId}/accept`
   - `POST /api/riders/offers/{offerId}/reject`

   Acceptance assigns the rider and consumes one capacity slot. Rejection
   causes the next eligible rider, ranked by Redis GEO distance, to be offered.

## Expiry, retry and recovery checks

- An offer expires 30 seconds after creation. The scheduler detects persisted
  overdue offers every second and tries the next rider; no in-memory timer is
  required.
- Leave an offer unanswered for 30 seconds, then verify the old offer is no
  longer returned and that the next eligible rider receives an offer.
- With no fresh online riders, the outbox row becomes retryable with
  exponential backoff. Send a fresh rider location and allow a retry interval
  to elapse; the order should then be offered.
- To inspect durable state while testing, query PostgreSQL:

  ```sql
  SELECT order_id, status, attempts, next_attempt_at, published_at
  FROM dispatch_outbox
  WHERE order_id = '<order UUID>';

  SELECT order_id, rider_id, status, expires_at
  FROM rider_offers
  WHERE order_id = '<order UUID>'
  ORDER BY created_at;
  ```

- A malformed message or repeated listener failure is attempted up to three
  times total and then republished to `tomato.dispatch.dead` after broker
  confirmation. Dead-letter redrive is an operational action; it is not an
  HTTP endpoint.

## Expected concurrency behavior

- Repeated delivery while an offer is active does not create another offer.
- Only one rider can accept an order; a second acceptance receives HTTP 409.
- Rider capacity is checked again under a PostgreSQL rider-row lock during
  acceptance.
- The PostgreSQL integration test
  `RiderDispatchConcurrencyPostgresTest` verifies row-lock capacity handling
  and the unique active-offer index when Docker/Testcontainers is available.

## Troubleshooting

| Symptom | Check |
|---|---|
| No outbox row | Confirm the order transition succeeded to READY |
| Outbox is `FAILED` | Check RabbitMQ reachability/credentials or that the order has eligible fresh riders |
| Outbox is `PUBLISHED`, no offer | Confirm `DISPATCH_ENABLED=true`, listener health, Redis availability and rider freshness |
| Message appears in the dead-letter queue | Inspect listener errors and payload, correct the cause, then manually redrive |
| Offer is not visible | Confirm rider ownership/JWT and that the offer has not expired |

Swagger tests alone do not verify RabbitMQ publisher confirms, Redis distance
ordering or PostgreSQL concurrency. Those checks require the corresponding
local service or the Docker-gated integration test.
