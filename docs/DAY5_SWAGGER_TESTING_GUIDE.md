# Day 5 — Swagger and Manual Tracking Test Guide

This guide exercises authenticated rider location ingestion, the customer
tracking snapshot, stage-aware ETA and SSE. Dispatch remains asynchronous and
payment-gated.

## 1. Start PostgreSQL, Redis and RabbitMQ

From the project root:

```powershell
docker compose up -d
```

The compose defaults are PostgreSQL user/password `tomato`/`tomato`,
RabbitMQ user/password `tomato`/`tomato`, and the default Redis port.
Configure the application in the same PowerShell session:

```powershell
$env:DB_URL="jdbc:postgresql://localhost:5432/tomato_live"
$env:DB_USERNAME="tomato"
$env:DB_PASSWORD="tomato"
$env:REDIS_HOST="localhost"
$env:REDIS_PORT="6379"
$env:RABBITMQ_HOST="localhost"
$env:RABBITMQ_PORT="5672"
$env:RABBITMQ_USERNAME="tomato"
$env:RABBITMQ_PASSWORD="tomato"
$env:DISPATCH_ENABLED="true"
$env:DISPATCH_RADIUS_KM="10"
$env:JWT_SECRET="replace-with-at-least-32-random-characters"
$env:PAYMENT_WEBHOOK_SECRET="local-day5-webhook-secret"
$env:AVERAGE_RIDER_SPEED_KMH="20"
$env:SERVER_PORT="18082"
.\mvnw.cmd spring-boot:run
```

Flyway applies V7 automatically. Existing migrations V1-V6 are unchanged.
Open `http://localhost:18082/docs` or
`http://localhost:18082/swagger-ui/index.html`.

## 2. Create test accounts and restaurant

In Swagger, register separate `CUSTOMER`, `RESTAURANT` and `RIDER` accounts
with `POST /api/auth/register`. Example:

```json
{
  "name": "Day 5 Customer",
  "email": "day5-customer@example.com",
  "password": "customer-pass-123",
  "role": "CUSTOMER"
}
```

Use `POST /api/auth/login` for each account, then click **Authorize** and enter
`Bearer <JWT>` for the role used by each request.

As the restaurant owner:

1. `POST /api/restaurants` with a restaurant close to the rider:

   ```json
   {
     "name": "Day 5 Test Restaurant",
     "email": "day5-restaurant@example.com",
     "address": "1 Test Street",
     "latitude": 17.385,
     "longitude": 78.4867,
     "active": true
   }
   ```

2. Add a menu item with `POST /api/restaurants/{id}/menu`:

   ```json
   {
     "name": "Tracking Meal",
     "description": "Day 5 test meal",
     "price": 12.50,
     "available": true
   }
   ```

Save the restaurant and menu-item UUIDs from the responses.

## 3. Ingest rider GPS pings

As the rider, call `POST /api/riders/location`:

```json
{
  "latitude": 17.385,
  "longitude": 78.4867
}
```

Only coordinates in latitude `[-90, 90]` and longitude `[-180, 180]` are
accepted. Try latitude `91` or longitude `181` to verify a `400` response.
The authenticated rider profile is selected from the JWT; the body cannot
select another rider.

For the manual dispatch flow, keep sending updates about every five seconds.
This PowerShell loop uses the rider JWT directly:

```powershell
$riderToken = "<rider JWT>"
while ($true) {
    Invoke-RestMethod `
      -Method Post `
      -Uri "http://localhost:18082/api/riders/location" `
      -Headers @{ Authorization = "Bearer $riderToken" } `
      -ContentType "application/json" `
      -Body '{"latitude":17.385,"longitude":78.4867}'
    Start-Sleep -Seconds 5
}
```

Stop with Ctrl+C when finished. In Swagger, call
`PUT /api/riders/availability` with `{"availability":"ONLINE"}`. A fresh
location is required before the rider can go online.

## 4. Create and dispatch a paid order

As the customer, call `POST /api/orders` with a unique `Idempotency-Key`
header. Delivery coordinates are optional for backwards compatibility but
required for ETA after pickup:

```json
{
  "restaurantId": "<restaurant UUID>",
  "total": 12.50,
  "deliveryLatitude": 17.39,
  "deliveryLongitude": 78.49,
  "items": [
    {
      "menuItemId": "<menu item UUID>",
      "quantity": 1
    }
  ]
}
```

Record the order UUID. Before rider assignment, request
`GET /api/orders/{orderId}/tracking` as the customer. It should return status
`PLACED`, no assigned rider, no coordinates, no ETA and `locationFresh=false`.

The dispatch gate requires both payment `PAID` and order status `READY`. For a
local test payment, post a signed webhook. Generate the signature over the
exact compact JSON body using PowerShell (the secret must match
`PAYMENT_WEBHOOK_SECRET`):

```powershell
$orderId = "<order UUID>"
$timestamp = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$body = '{"eventId":"day5-test-001","type":"payment.succeeded","orderId":"' +
        $orderId + '","amount":12.50}'
$hmac = [System.Security.Cryptography.HMACSHA256]::new(
    [Text.Encoding]::UTF8.GetBytes($env:PAYMENT_WEBHOOK_SECRET))
$signedBytes = [Text.Encoding]::UTF8.GetBytes("$timestamp.$body")
$digest = [BitConverter]::ToString(
    $hmac.ComputeHash($signedBytes)).Replace("-", "").ToLowerInvariant()
$signature = "t=$timestamp,v1=$digest"
Invoke-RestMethod `
  -Method Post `
  -Uri "http://localhost:18082/api/payments/webhook" `
  -Headers @{ "X-Signature" = $signature } `
  -ContentType "application/json" `
  -Body $body
```

As the restaurant owner, call `POST /api/orders/{orderId}/accept` and then
`POST /api/orders/{orderId}/ready`. Wait for the outbox publisher and RabbitMQ
consumer. As the rider, use `GET /api/riders/{riderId}/offers` and accept the
offer through `POST /api/riders/offers/{offerId}/accept`.

## 5. Verify tracking and ETA stages

As the customer, request `GET /api/orders/{orderId}/tracking`:

- After assignment and before pickup (`READY`), the ETA destination is the
  restaurant.
- After the assigned rider calls `POST /api/orders/{orderId}/picked-up`, the
  ETA destination is the customer's delivery coordinates.
- After `POST /api/orders/{orderId}/delivered`, rider coordinates and ETA are
  omitted.

The response contains order status, assigned rider, latitude/longitude,
`lastLocationUpdate`, `estimatedArrivalTime` and `locationFresh`. ETA is a
straight-line Haversine estimate using `AVERAGE_RIDER_SPEED_KMH` (default
20 km/h), not a traffic-aware route or delivery guarantee. If delivery
coordinates were omitted, the post-pickup ETA is null.

To test stale data, stop the rider ping loop and wait more than 60 seconds.
The snapshot should retain the last-known coordinates and timestamp, set
`locationFresh=false`, and return no ETA. The scheduled availability sync runs
every 15 seconds.

## 6. Subscribe to SSE

Start this command with an authorized customer JWT in another PowerShell
window. The stream first emits a `tracking` snapshot, followed by `status`,
`location` and periodic `heartbeat` events:

```powershell
$customerToken = "<customer JWT>"
curl.exe -N `
  -H "Authorization: Bearer $customerToken" `
  "http://localhost:18082/api/orders/<order UUID>/tracking/stream"
```

Keep the stream open, then update the rider location, pick up the order, and
deliver it. The client should receive `location` and `status` events. The stream
closes after cancellation or delivery. SSE clients must reconnect and fetch a
snapshot after disconnect; subscribers are process-local.

## 7. Verify access rules and errors

- A different customer calling either tracking endpoint receives `403`.
- An unassigned rider cannot subscribe as a rider.
- The assigned rider, owning restaurant, and `ADMIN` role are authorized.
- Unknown order IDs return `404`.
- No assigned rider or missing Redis location returns empty location/ETA.
- A location older than 60 seconds is returned as stale without an ETA.
- Invalid coordinates return `400`; a rider cannot submit an identity in the
  request to update another rider.

Swagger can execute the snapshot endpoint directly. For a persistent SSE
connection use `curl.exe -N`; the **Try it out** interface may not render a
long-lived event stream.

## Notes on what this verifies

The unit tests cover Redis write/read mapping, duplicate pings, stale/missing
location, ETA route stages, ownership, event delivery and disconnect cleanup.
The Testcontainers suite covers PostgreSQL migration/integration and RabbitMQ
when Docker is available. Manual Swagger calls require PostgreSQL, Redis and
RabbitMQ actually running; passing a unit or container-skipped test is not
proof that external local services are reachable.
