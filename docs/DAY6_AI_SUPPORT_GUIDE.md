# Day 6 — AI Customer Support

## Architecture

The support module is part of the existing Spring Boot modular monolith. It
does not add a database table, mutate orders, initiate payment, or trigger
dispatch.

```mermaid
flowchart LR
    Customer["Authenticated customer"]
    Security["Spring Security + JWT"]
    Controller["POST /api/support/chat"]
    Context["Owner-scoped SupportContextService"]
    Orders[("PostgreSQL orders, items, payment state")]
    Menus[("PostgreSQL restaurant menus")]
    Tracking["Existing order tracking service"]
    Redis[("Redis rider location")]
    Fallback["Local factual fallback"]
    Provider["Configured OpenAI-compatible API<br/>opt-in only"]

    Customer -->|message + optional orderId| Security
    Security --> Controller
    Controller --> Context
    Context -->|customer_id scoped query| Orders
    Context -->|menus from owned-order restaurants| Menus
    Context -->|fresh ETA only; no raw coordinates| Tracking
    Tracking --> Redis
    Context --> Fallback
    Context -.->|SUPPORT_AI_ENABLED=true| Provider
    Fallback --> Controller
    Provider --> Controller
    Controller --> Customer
```

### Data and security boundaries

- Only authenticated users with the `CUSTOMER` role can call the endpoint.
- A supplied order ID is looked up with both the order ID and authenticated
  customer ID. Unknown and other-customer orders both return `404`.
- Without an order ID, context contains at most the customer's five most recent
  orders. Menus are restricted to restaurants in that scoped order history;
  only the first twenty available menu items per restaurant are included.
- The provider context includes order reference suffixes, order/payment status,
  totals, line items, restaurant names, rider-assigned state, and an ETA when
  available. It excludes customer identity/contact details, delivery address,
  full order IDs, rider IDs, and raw GPS coordinates.
- Redis missing a rider point produces no ETA. Redis unavailability is
  represented as unavailable tracking context; order and payment facts remain
  available.
- Every answer identifies `AI_ASSISTED` or `LOCAL_FALLBACK`. Provider failure
  uses an explicit `PROVIDER_UNAVAILABLE` fallback reason.
- Chat requests and responses are not stored. The support service has no order
  mutation, payment, refund, or dispatch tools.
- AI is disabled by default. When enabled, the question and minimized facts
  are sent to the configured endpoint. Enable it only for an endpoint approved
  to process this information; use a local/private OpenAI-compatible runtime
  where required.

## API

### `POST /api/support/chat`

Requires `Authorization: Bearer <customer-jwt>`.

Request:

```json
{
  "message": "Is my order paid, and when should it arrive?",
  "orderId": "00000000-0000-0000-0000-000000000000"
}
```

`orderId` is optional. `message` must contain 1–1000 non-whitespace
characters. A successful response includes `answer`, the supplied `orderId`
(or `null`), a short `orderReference` when order data is available, `mode`,
`fallbackReason`, and `generatedAt`.

Example local fallback:

```json
{
  "answer": "Order 1234abcd is READY; payment is PENDING. A rider has not been assigned yet.",
  "orderId": "00000000-0000-0000-0000-000000000000",
  "orderReference": "1234abcd",
  "mode": "LOCAL_FALLBACK",
  "fallbackReason": "AI_DISABLED",
  "generatedAt": "2026-01-01T10:00:00Z"
}
```

The response order ID is echoed only to the authenticated caller; the model
context receives an abbreviated reference. An ETA remains an estimate, not a
delivery guarantee.

## Provider configuration

The client implements the OpenAI-compatible `POST /chat/completions` contract.
The default endpoint points to local Ollama, but it is not called unless
`SUPPORT_AI_ENABLED=true`.

Example for a local OpenAI-compatible runtime:

```powershell
$env:SUPPORT_AI_ENABLED="true"
$env:SUPPORT_AI_BASE_URL="http://localhost:11434/v1"
$env:SUPPORT_AI_MODEL="qwen2.5:7b"
$env:SUPPORT_AI_API_KEY=""
$env:SUPPORT_AI_CONNECT_TIMEOUT="2s"
$env:SUPPORT_AI_RESPONSE_TIMEOUT="15s"
```

For a remote provider, set its approved base URL, model, and API key through
environment variables or a secret manager. Never commit a real API key or
place one in source control. The API key is sent only as an Authorization
header and is not included in application logs or API responses. On a provider
timeout/error or an empty provider response, the API returns a factual local
fallback and marks `fallbackReason` as `PROVIDER_UNAVAILABLE`.

## Swagger walkthrough

1. Start PostgreSQL, Redis, and RabbitMQ as described in the README, then start
   the application. Flyway applies the existing migrations; Day 6 adds none.
2. Open `http://localhost:18082/docs` (or
   `http://localhost:18082/swagger-ui/index.html`).
3. Use `POST /api/auth/register` with role `CUSTOMER`, then
   `POST /api/auth/login`. Copy the JWT and select **Authorize** to enter
   `Bearer <token>`.
4. Use `POST /api/support/chat` with a message and no `orderId`. With an empty
   order history, the response is a local fallback explaining that no order
   facts are available.
5. To test real order context, create a restaurant and menu item with a
   restaurant account, then create a customer order using that menu item and
   its exact total. `POST /api/orders` requires an `Idempotency-Key` header;
   an example body is:

   ```json
   {
     "restaurantId": "00000000-0000-0000-0000-000000000001",
     "total": 12.50,
     "deliveryLatitude": 17.38,
     "deliveryLongitude": 78.48,
     "items": [
       {
         "menuItemId": "00000000-0000-0000-0000-000000000002",
         "quantity": 1
       }
     ]
   }
   ```

   Ask support with that order's ID. The response reflects the persisted
   order/payment state, rider assignment and, if available, a fresh ETA.
   Payment initiation with a provider is not implemented; use the signed
   webhook workflow in the Day 5 guide for a local payment-state test.
6. Register a second customer and submit the first customer's order ID while
   authenticated as the second account. The result must be `404 NOT_FOUND`.
7. To test AI locally, configure an installed local OpenAI-compatible model
   using the environment variables above and restart. `mode` should be
   `AI_ASSISTED`. Stop the local model and retry: `mode` should be
   `LOCAL_FALLBACK` with `PROVIDER_UNAVAILABLE`.
8. Check validation with a blank message and with more than 1000 characters;
   both requests should return `400`. An unauthenticated request returns
   `401`; a valid token for a non-customer role returns `403`.

## Automated tests

```powershell
.\mvnw.cmd "-Dtest=SupportServiceTest,SupportContextServiceTest,OpenAiCompatibleSupportAiClientTest,OrderServiceTest,TomatoLiveBackendApplicationTests" test
.\mvnw.cmd clean test
.\mvnw.cmd clean verify
```

The provider client test uses a local mock HTTP server; no provider credential
or external AI service is required for automated tests.
