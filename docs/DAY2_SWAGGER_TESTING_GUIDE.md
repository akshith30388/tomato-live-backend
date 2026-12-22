# Day 2 Swagger Testing Guide

## Start the application

The application uses local PostgreSQL 18.4:

```powershell
cd C:\Users\akshi\OneDrive\Desktop\OpenAi\tomato-live-backend\tomato-live-backend
$env:SERVER_PORT="18082"
.\mvnw.cmd spring-boot:run
```

Open:

- `http://localhost:18082/swagger-ui/index.html`
- `http://localhost:18082/docs`
- `http://localhost:18082/v3/api-docs`

Use **Authorize** and enter only the JWT value. Do not include the word `Bearer` inside the Swagger value; the UI adds it.

Redis and RabbitMQ are not required for basic PostgreSQL and Swagger startup. Rider location calls return `503 REDIS_UNAVAILABLE` if Redis is unavailable. Dispatch consumers are disabled unless `DISPATCH_ENABLED=true` and RabbitMQ is running.

## Endpoint reference

### Authentication

| Method | Endpoint | Access | Request |
|---|---|---|---|
| POST | `/api/auth/register` | Public | `{"name":"Customer","email":"customer@example.com","password":"StrongPassword123","role":"CUSTOMER"}` |
| POST | `/api/auth/login` | Public | `{"email":"customer@example.com","password":"StrongPassword123"}` |

Registration also supports `RESTAURANT` and `RIDER`. Public `ADMIN` registration is forbidden.

Login response:

```json
{
  "id": "uuid",
  "name": "Customer",
  "email": "customer@example.com",
  "role": "CUSTOMER",
  "accessToken": "jwt",
  "tokenType": "Bearer"
}
```

### Restaurants and menus

| Method | Endpoint | Access | Role |
|---|---|---|---|
| POST | `/api/restaurants` | JWT | RESTAURANT or ADMIN |
| GET | `/api/restaurants` | Public | None |
| GET | `/api/restaurants/{id}` | Public | None |
| PUT | `/api/restaurants/{id}` | JWT | Owner restaurant or ADMIN |
| POST | `/api/restaurants/{id}/menu` | JWT | Owner restaurant or ADMIN |
| GET | `/api/restaurants/{id}/menu` | Public | None |
| PUT | `/api/restaurants/{id}/menu/{itemId}` | JWT | Owner restaurant or ADMIN |

Create restaurant:

```json
{
  "name": "Day2 Bistro",
  "email": "day2bistro@example.com",
  "address": "1 Main Road",
  "latitude": 17.385,
  "longitude": 78.4867,
  "active": true
}
```

Create or update menu item:

```json
{
  "name": "Veg Bowl",
  "description": "Fresh bowl",
  "price": 450.00,
  "available": true
}
```

Possible errors: `401`, `403`, `404`, `409`, `400`.

### Orders

| Method | Endpoint | Access | Role |
|---|---|---|---|
| POST | `/api/orders` | JWT | CUSTOMER |
| GET | `/api/orders` | JWT | CUSTOMER |
| GET | `/api/orders/{orderId}` | JWT | Owning CUSTOMER |
| POST | `/api/orders/{orderId}/accept` | JWT | Owning RESTAURANT |
| POST | `/api/orders/{orderId}/ready` | JWT | Owning RESTAURANT |
| POST | `/api/orders/{orderId}/picked-up` | JWT | Assigned RIDER |
| POST | `/api/orders/{orderId}/delivered` | JWT | Assigned RIDER |
| POST | `/api/orders/{orderId}/cancel` | JWT | Owning CUSTOMER |
| POST | `/api/orders/{orderId}/restaurant-cancel` | JWT | Owning RESTAURANT |

Create order:

```json
{
  "restaurantId": "restaurant-uuid",
  "total": 450.00,
  "items": [
    {
      "menuItemId": "menu-item-uuid",
      "quantity": 1
    }
  ]
}
```

Required header:

```text
Idempotency-Key: unique-order-key-001
```

Basic response:

```json
{
  "id": "order-uuid",
  "status": "PLACED",
  "total": 450.00
}
```

### Riders

| Method | Endpoint | Access | Role |
|---|---|---|---|
| GET | `/api/riders/me` | JWT | RIDER |
| PUT | `/api/riders/availability` | JWT | RIDER |
| POST | `/api/riders/location` | JWT | RIDER |
| GET | `/api/riders/{riderId}/offers` | JWT | Owning RIDER |
| POST | `/api/riders/offers/{offerId}/accept` | JWT | Owning RIDER |
| POST | `/api/riders/offers/{offerId}/reject` | JWT | Owning RIDER |

Availability:

```json
{
  "availability": "ONLINE"
}
```

Location:

```json
{
  "latitude": 17.385,
  "longitude": 78.4867
}
```

The rider must send a location before changing from `OFFLINE` to `ONLINE`.

## Ordered manual workflow

### Scenario 1: Restaurant workflow

1. Register a `RESTAURANT` user.
2. Log in and authorize Swagger.
3. Create a restaurant.
4. Add at least one available menu item.
5. Use public browse endpoints to verify the restaurant and menu.

### Scenario 2: Customer workflow

1. Register a `CUSTOMER`.
2. Log in and authorize Swagger again.
3. Browse restaurants and menu.
4. Copy the restaurant and menu UUIDs.
5. Create an order with matching `restaurantId`, `menuItemId`, quantity and total.
6. Repeat with the same key and payload.
7. Repeat with the same key and a different total or item quantity.

Expected:

- Identical retry: original order returned.
- Different payload: `409 CONFLICT`.
- Missing key: `400 BAD_REQUEST`.

### Scenario 3: Restaurant order processing

1. Authorize with the restaurant owner's JWT.
2. Call `POST /api/orders/{orderId}/accept`.
3. Call `POST /api/orders/{orderId}/ready`.

Only `PLACED -> ACCEPTED -> READY` is valid in this sequence.

Restaurant cancellation is available before READY using `/restaurant-cancel`.

### Scenario 4: Rider workflow

1. Register and log in as a `RIDER`.
2. Submit location.
3. Set availability to `ONLINE`.
4. Retrieve rider profile.
5. Retrieve offers only after dispatch infrastructure provides an offer.
6. Accept or reject an offered order.
7. If assigned, use the rider JWT to call picked-up and delivered.

Offers expire after 30 seconds. Accepting an expired offer returns `409`.

### Scenario 5: Security testing

- Call `/api/orders` without JWT: `401`.
- Try another customer's order ID: `403`.
- Try another owner's restaurant update: `403`.
- Try another rider's offer: `403`.
- Try a restaurant operation with a customer JWT: `403`.
- Try public `ADMIN` registration: `403`.

### Scenario 6: Invalid state transitions

Try:

- Accepting a `READY` order.
- Marking `PLACED` directly as READY.
- Marking an unassigned rider order as picked-up.
- Marking `PLACED` directly as delivered.

These are rejected with `409 INVALID_STATE_TRANSITION` or `403`, depending on ownership.

## Common HTTP errors

| Status | Meaning |
|---|---|
| 400 | Invalid JSON, missing/invalid fields or missing Idempotency-Key |
| 401 | Missing or invalid JWT |
| 403 | Authenticated user lacks the required role or ownership |
| 404 | Restaurant, menu item, order or rider not found |
| 409 | Idempotency conflict, inactive resource or invalid state transition |
| 503 | Redis unavailable for location or availability operations |
