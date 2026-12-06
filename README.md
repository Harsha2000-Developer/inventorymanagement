# inventorymanagement

Stock service for the ecommerce platform. It owns how many of each product can be sold and holds
stock for orders during checkout. It never calls another service: it learns about products from
`products.v1` and takes part in the checkout saga through Kafka commands and replies.

| | |
| --- | --- |
| Language / framework | Java 21, Spring Boot 4.2 (virtual threads) |
| Storage | PostgreSQL 17, schema managed by Flyway |
| Messaging | Kafka: idempotent consumers, dead-letter topics, transactional outbox |
| Security | OAuth2 resource server, JWT bearer tokens |
| Ports | 9003 API, 9103 management locally; 8080 and 8081 in containers |

## Design

```
 products.v1 ──────────▶ messaging ──▶ CatalogService ──▶ known_products
 inventory.commands.v1 ─▶ messaging ──▶ ReservationService ──▶ stock_items, reservations
                             │                 │
                         processed_events      └──▶ outbox ──▶ inventory.v1 (replies)
 HTTPS + JWT ──────────▶ api ──▶ StockService
```

| Package | Responsibility |
| --- | --- |
| `api` | REST controller, request and response records |
| `domain` | Stock, reservation and product-copy entities and their rules |
| `persistence` | Spring Data repositories with row locks |
| `messaging` | Kafka listeners, envelope parsing and validation, idempotent inbox |
| `events` | Reply payloads, topic names, outbox writer and relay |
| `security` | Filter chain, Keycloak role mapping, problem JSON for 401 and 403 |
| `error` | Global exception handler: every error is `application/problem+json` |
| `config` | Validated settings, consumer error handling, topic creation, OpenAPI |

ArchUnit tests enforce the boundaries, including that the domain never imports Kafka types.

**Reservations are all or nothing.** A `ReserveStock` command either holds every item or none.
Stock rows are locked in product ID order, so concurrent orders cannot oversell or deadlock.
`available` is what can be sold; `reserved` is held for orders being paid for. The database
rejects negative values as a last line of defence.

**Every command is safe to repeat.** The reservation's ID is the order ID. Repeating a command
answers again without changing stock, and a release that arrives before its reserve (the saga
timed out) leaves a marker so the late reserve is rejected instead of holding stock forever.

**Idempotent consumers.** Each event ID is stored in `processed_events` in the same transaction
as its effects, so redelivered messages are skipped. Product snapshots carry a `revision`; older
ones are ignored, so reordering cannot bring back a deactivated product.

**Failures.** A failing message is retried with exponential backoff (1 s doubling to 30 s, 5
retries). Messages that can never succeed, such as invalid JSON, an invalid payload or a commit for
a rejected reservation, go straight to `<topic>.inventorymanagement.dlt` with the error in the
headers, and the partition moves on.

## API

All routes need `Authorization: Bearer <JWT>` with audience `ecommerce-api`. Swagger UI:
`http://localhost:9003/swagger-ui.html` (disabled in prod).

| Method and path | Who | Result |
| --- | --- | --- |
| `GET /api/v1/inventory/{productId}` | any signed-in user | 200 `{productId, available, reserved}`; 404 `PRODUCT_NOT_FOUND` |
| `PUT /api/v1/inventory/{productId}` | `admin` | 200; body `{"available": 25}` sets sellable stock after a count; held stock stays held |
| `GET /api/v1/inventory/reservations/{orderId}` | `admin` | 200 with status, items and reject reason; 404 `RESERVATION_NOT_FOUND` |

Reservations are not created over HTTP; see the commands below. Errors follow RFC 9457 with a
stable `code`: `VALIDATION_FAILED`, `MALFORMED_BODY`, `INVALID_PARAMETER`, `UNAUTHENTICATED`,
`ACCESS_DENIED`, `PRODUCT_NOT_FOUND`, `RESERVATION_NOT_FOUND`, `CONCURRENT_UPDATE`,
`RESOURCE_BUSY` or `INTERNAL_ERROR`.

## Messages

Schemas are in `ecommerce-platform/contracts/events/`.

**Consumed**

| Topic | Type | Effect |
| --- | --- | --- |
| `products.v1` | `ProductCreated`, `ProductUpdated` | Updates the local product copy (id, active, revision) |
| `inventory.commands.v1` | `com.ecommerce.inventory.ReserveStock` `{orderId, items:[{productId, quantity}]}` | Holds stock; answers `StockReserved` or `StockRejected` |
| | `com.ecommerce.inventory.CommitReservation` `{orderId}` | Removes held stock for good; answers `ReservationCommitted` |
| | `com.ecommerce.inventory.ReleaseReservation` `{orderId}` | Returns held stock; answers `ReservationReleased` |

**Published** on `inventory.v1`, key = order ID:

| Type | Data |
| --- | --- |
| `com.ecommerce.inventory.StockReserved` | `{orderId}` |
| `com.ecommerce.inventory.StockRejected` | `{orderId, reason, productIds}`; reason `OUT_OF_STOCK`, `PRODUCT_UNAVAILABLE` or `RESERVATION_RELEASED` |
| `com.ecommerce.inventory.ReservationCommitted` | `{orderId}` |
| `com.ecommerce.inventory.ReservationReleased` | `{orderId}` |

The metric `inventory_reservations_total{outcome}` counts reserved, rejected, committed and
released orders.

## Configuration

| Variable | Default | Purpose |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | none | `local`, `dev`, `staging` or `prod` |
| `PORT` / `MANAGEMENT_PORT` | 9003 / 9103 | API and actuator ports |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5432/inventory` | JDBC URL |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | `inventory` / empty | Database credentials (from Secrets Manager in AWS) |
| `DATABASE_POOL_SIZE` | 10 | Hikari pool size |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka brokers |
| `OAUTH2_ISSUER_URI` | `http://localhost:8180/realms/ecommerce` | Token issuer |
| `OAUTH2_AUDIENCE` | `ecommerce-api` | Required `aud` claim |
| `KAFKA_LISTENER_CONCURRENCY` | 3 | Consumer threads per listener (at most the partition count) |
| `TRACING_SAMPLING_PROBABILITY` | 0.1 (1.0 local and dev) | Share of requests traced |
| `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` | unset | OTLP traces endpoint |

`app.*` settings (outbox interval, batch size, topic creation, consumer retries and backoff) are bound to the validated
`AppProperties` record, so a bad value stops startup. Profiles:

| Profile | Used by | Differences |
| --- | --- | --- |
| `local` | developers, Docker Compose | Creates topics, plain logs, full tracing |
| `test` | integration tests | Testcontainers Postgres and Kafka |
| `dev`, `staging`, `prod` | EKS | MSK over IAM, JSON (ECS) logs, Swagger off in prod |

## How to run

### Tests

```bash
mvn verify
```

Runs unit tests, MVC slice tests, ArchUnit rules and integration tests against real Postgres and
Kafka in Docker (Testcontainers). Without Docker the integration tests are skipped. CI enforces
80% line coverage; the JaCoCo report is in `target/site/jacoco/index.html`.

### Locally with the platform stack

The [ecommerce-platform](../ecommerce-platform) repo starts Postgres, Kafka, Keycloak and all
services with Docker Compose:

```bash
cd ../ecommerce-platform
docker compose up -d
```

To run only this service from your IDE against that stack:

```bash
docker compose -f ../ecommerce-platform/compose.yaml up -d postgres kafka keycloak
SPRING_PROFILES_ACTIVE=local mvn spring-boot:run
```

Get a token for the test user `admin` (password `admin`) and set stock for a product:

```bash
TOKEN=$(curl -s -d grant_type=password -d client_id=ecommerce-cli -d username=admin -d password=admin \
  http://localhost:8180/realms/ecommerce/protocol/openid-connect/token | jq -r .access_token)
curl -s -X PUT localhost:9003/api/v1/inventory/<product-id> -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"available":25}'
```

### Docker image

```bash
docker build -t ecommerce/inventorymanagement:dev .
```

Multi-stage build on Eclipse Temurin 21; runs as a non-root user with Spring Boot's layered jar.

### Kubernetes

The Helm chart is in `deploy/helm/inventorymanagement` with values per environment:

```bash
helm upgrade --install inventorymanagement deploy/helm/inventorymanagement -n ecommerce \
  -f deploy/helm/inventorymanagement/values-dev.yaml \
  --set image.tag=<git-sha> \
  --set config.DATABASE_URL=<terraform output database_jdbc_url> \
  --set externalSecret.remoteKey=<terraform output database_secret_arn> \
  --set config.KAFKA_BOOTSTRAP_SERVERS=<platform output msk_bootstrap_brokers_iam> \
  --set config.OAUTH2_ISSUER_URI=<issuer>
```

It deploys the service with probes, resource limits, a read-only root file system, an HPA, a
PodDisruptionBudget, a NetworkPolicy, a ServiceMonitor for Prometheus, an ALB Ingress for
`/api/v1/inventory`, and an ExternalSecret that copies the database credentials from Secrets Manager.
CI normally does this; see below.

### AWS infrastructure (Terraform)

`infra/terraform` creates what this service owns. Shared infrastructure (VPC, EKS, MSK, ingress
controller, External Secrets) comes from `ecommerce-platform`.

| Stack | Creates |
| --- | --- |
| `envs/shared` | ECR repository (immutable tags, scan on push) |
| `envs/dev`, `staging`, `prod` | RDS Postgres 17 (encrypted, SSL only, managed password, Multi-AZ in prod), `inventory.v1` topic, dead-letter topics, IAM role (read `products.v1` and `inventory.commands.v1`) for the pods bound with EKS Pod Identity |

```bash
cp infra/terraform/envs/backend.hcl.example infra/terraform/envs/backend.hcl   # fill in the bucket
cd infra/terraform/envs/dev
terraform init -backend-config=../backend.hcl
terraform plan -var state_bucket=<bucket>
```

## CI/CD

`.github/workflows/ci.yml` calls the shared pipeline in `ecommerce-platform`: build and test,
CodeQL, dependency and image scans, Helm lint, Terraform checks and plan on pull requests; on
`main` it pushes the image to ECR and deploys to dev, then to staging and prod after approval in
GitHub environments.
