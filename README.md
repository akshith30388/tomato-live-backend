# Tomato Live Backend

Modular monolith Spring Boot backend for food ordering and JWT authentication.

## Architecture

The application is one deployable Spring Boot process. Day 1 packages business
areas by module:

```text
com.tomato.live
├── auth        Registration, login and JWT security
├── user        User entity and persistence
├── restaurant  Restaurant entity and persistence
├── order       Order creation and idempotency
├── common      Shared enums and error handling
└── config      Security and OpenAPI configuration
```

RabbitMQ, Redis and PostgreSQL dependencies are configured. Rider dispatch,
payment verification, live tracking and AI support are not implemented.

## Technology

- Java 21
- Spring Boot 4.2.1
- PostgreSQL
- Redis
- RabbitMQ
- Flyway
- Spring Security and JJWT
- SpringDoc OpenAPI
- Maven

## Local Infrastructure

Copy the environment template and provide local values:

```powershell
Copy-Item .env.example .env
docker compose --env-file .env up -d
```

PostgreSQL, Redis and RabbitMQ health:

```powershell
docker compose ps
```

RabbitMQ management UI: `http://localhost:15672`

PostgreSQL: `localhost:5432`  
Redis: `localhost:6379`

## Run the Application

```powershell
$env:DB_URL="jdbc:postgresql://localhost:5432/tomato_live"
$env:DB_USERNAME="tomato"
$env:DB_PASSWORD="replace-me"
$env:RABBITMQ_USERNAME="tomato"
$env:RABBITMQ_PASSWORD="replace-me"
$env:JWT_SECRET="replace-with-at-least-32-random-characters"
.\mvnw.cmd spring-boot:run
```

For a local HTTP audit without Docker or external infrastructure, the repository
also provides an audit profile with an in-memory H2 database:

```powershell
$env:SERVER_PORT="18080"
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=audit"
```

The audit profile disables Flyway and RabbitMQ listeners. It is for local
verification only and must not be used as the production database configuration.

Swagger UI: `http://localhost:8080/docs`

Compatible Swagger routes:

- `http://localhost:8080/docs` - redirects to Swagger UI
- `http://localhost:8080/swagger-ui/index.html` - Swagger UI
- `http://localhost:8080/v3/api-docs` - OpenAPI JSON

## Authentication

Register:

```http
POST /api/auth/register
Content-Type: application/json

{
  "name": "Alex",
  "email": "alex@example.com",
  "password": "StrongPassword123",
  "role": "CUSTOMER"
}
```

Login:

```http
POST /api/auth/login
Content-Type: application/json

{
  "email": "alex@example.com",
  "password": "StrongPassword123"
}
```

Public registration does not allow `ADMIN`.

## Order Creation

```http
POST /api/orders
Authorization: Bearer <jwt>
Idempotency-Key: client-generated-unique-key
Content-Type: application/json

{
  "restaurantId": "<restaurant-uuid>",
  "total": 450.00
}
```

Only authenticated `CUSTOMER` users can create orders. The customer identity
always comes from the JWT principal. Reusing a key for the same customer and
same payload returns the original order. Reusing the key for a different payload
returns HTTP 409.

## Idempotency

The database constraint `(customer_id, idempotency_key)` is authoritative.
Every request is hashed using the customer ID, restaurant ID and normalized
total. PostgreSQL's `ON CONFLICT DO NOTHING` handles simultaneous application
instances without Java synchronization or in-memory state.

## Tests

```powershell
.\mvnw.cmd test
```

Testcontainers requires Docker for PostgreSQL integration tests.
