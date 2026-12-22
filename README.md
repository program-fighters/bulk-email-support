# Bulk Email Management

Java 21 / Spring Boot 3.5 service for administrating users, reusable templates, recipient groups, and asynchronous bulk email jobs. The UI is served by Spring Boot at `/`; APIs are under `/api/v1`.

## Run locally

Prerequisites: Docker Compose v2 and (for local compilation) Java 21 and Maven 3.9+.

```powershell
docker compose up --build
```

Open:

- UI: http://localhost:8080
- Swagger: http://localhost:8080/swagger-ui.html
- MailHog inbox: http://localhost:8025
- Actuator health: http://localhost:8080/actuator/health

The local compose profile creates `admin@example.com` with password `Admin@12345` on first startup. This is a development-only credential. Before exposing the service, set unique `BOOTSTRAP_ADMIN_PASSWORD` and a cryptographically random `JWT_SECRET` (at least 32 bytes). Do not use the compose defaults in a shared or production environment.

For a host-run application with the compose infrastructure, use `KAFKA_BOOTSTRAP_SERVERS=localhost:29092`, then run `mvn spring-boot:run`. For other deployments, start a MongoDB replica set and Kafka and set `MONGODB_URI`, `KAFKA_BOOTSTRAP_SERVERS`, `JWT_SECRET`, and `BOOTSTRAP_ADMIN_*`; Mongo transactions require a replica set. SMTP settings use `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_AUTH`, and `SMTP_STARTTLS`.

## Roles and UI

The sidebar is role-aware; server-side authorization remains authoritative.

- **SYSTEM_ADMIN:** dashboard, user administration and user audit, email template CRUD/version history/attachments, common header/footer components, all groups and jobs, profile, and audit search.
- **MAILER:** dashboard, owned groups and recipients (API/CSV/XLSX imports), permitted active templates, job creation and monitoring, profile and password change.

Template previews run in a sandboxed iframe. For recipient imports, the first row is the header; the email column defaults to `email`, the name column to `name`, and remaining columns are retained as recipient attributes. Supported duplicate policies are `SKIP`, `UPDATE`, and `REJECT`.

## Asynchronous processing and recovery

MongoDB is the source of truth. Kafka messages carry only event/job/recipient identifiers and an attempt fence.

1. Job creation commits the job snapshot, history, and job-event outbox record; it returns without sending email.
2. The materializer expands each selected group in bounded batches. Each Mongo transaction persists recipient execution records, corresponding outbox events, counters, and the cursor. The unique `(jobId,email)` index prevents duplicates between groups. An interrupted expansion resumes from the saved cursor.
3. The outbox relay leases pending records, publishes to Kafka, waits for broker acknowledgement, and marks them published. An interrupted relay's lease expires and the event is retried. A consumer claim uses an atomic status/attempt compare-and-set, so stale or duplicate messages cannot claim a sent or superseded execution.
4. The consumer persists its recipient result before acknowledging the Kafka offset. Provider errors become database-backed `RETRY_PENDING` records with exponential backoff; the recovery scheduler creates a fresh outbox event when due.
5. On restart or consumer loss, the recovery scheduler resumes incomplete materialization, releases expired leases, recovers stale `PROCESSING` recipients, republishes due retries/stale queued work, and reconciles counters. A distributed Mongo lock prevents concurrent recovery passes.

Delivery is at-least-once, not exactly-once. If a provider accepts an email and the process crashes before MongoDB records `SENT`, recovery may send it again. A stable per-recipient idempotency key is supplied to providers/adapters; actual deduplication depends on provider support. The local SMTP/MailHog adapter does not provide an exactly-once guarantee.

The default provider is SMTP. `EMAIL_PROVIDER` supports `smtp`, `ses` (SMTP adapter), `sendgrid`, and `log` (development/testing). Configure provider credentials through environment variables. Provider throughput/concurrency are configurable with `EMAIL_RATE_PER_SECOND` and `EMAIL_MAX_CONCURRENT`.

## Data and operations

Important collections include:

| Collection | Purpose |
|---|---|
| `users`, `refresh_tokens`, `revoked_access_tokens`, `password_reset_tokens` | Accounts and token lifecycle |
| `email_templates`, `email_template_versions`, `email_template_headers`, `email_template_footers` | Templates, version snapshots, reusable components |
| `email_template_attachments`, GridFS `attachments` | Attachment metadata and binary content |
| `recipient_groups`, `group_recipients`, `recipient_import_jobs` | Groups, recipients, and resumable imports |
| `email_jobs`, `email_job_recipients`, `email_outbox` | Durable jobs, recipient states, and event relay |
| `email_delivery_attempts`, `email_job_history`, `audit_logs` | Delivery history and audit trail |

MongoDB indexes are declared on document types (unique email/group and job/recipient keys, owner/status/lease/retry lookup indexes, and retention TTL indexes). Run a replica set for MongoDB multi-document transactions. The compose file provisions a single-node replica set and single-broker Kafka for local development; production must use replicated MongoDB/Kafka clusters, TLS/SASL, secrets management, provider-side rate limits, alerting, and backup/restore procedures.

Metrics are exposed through Actuator, including Prometheus at `/actuator/prometheus`. Health is exposed at `/actuator/health`. Keep actuator metrics access and the API behind a trusted ingress in production.

## API examples

Authenticate:

```http
POST /api/v1/auth/login
Content-Type: application/json

{"email":"admin@example.com","password":"<configured-password>"}
```

Create a group, add recipients, then create a job using the returned IDs:

```http
POST /api/v1/groups
Authorization: Bearer <access-token>
Content-Type: application/json

{"groupName":"Monthly notices","description":"June campaign"}
```

```http
POST /api/v1/groups/{groupId}/recipients
Authorization: Bearer <access-token>
Content-Type: application/json

{"recipients":[{"email":"person@example.com","name":"Pat","attributes":{"userName":"Pat","referenceNumber":"REF001"}}],"duplicatePolicy":"SKIP"}
```

```http
POST /api/v1/email/jobs
Authorization: Bearer <access-token>
Content-Type: application/json

{"jobName":"Monthly notification","templateId":"<templateId>","groupIds":["<groupId>"],"executionMode":"IMMEDIATE","executionData":{}}
```

The accepted response includes `jobId`; poll `GET /api/v1/email/jobs/{jobId}/progress` or use the live-updating job monitor. Job recipient statuses, failures, attempts, statistics, and execution history are separately addressable under `/api/v1/email/jobs/{jobId}`.

## Build and tests

```powershell
mvn test
mvn package
```

The unit tests cover placeholder escaping, template rendering, file signature checks, email validation, retry scheduling, job progress, and email-consumer idempotent claims. Integration testing against real MongoDB/Kafka should be run using the local Compose services before deploying changes to those infrastructure paths.
