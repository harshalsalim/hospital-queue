# Progress log (update after every task)

## Decisions
- Modular monolith, ONE Maven project, one package per module.
- Java 21, Spring Boot 4.1.2, PostgreSQL + Flyway, Redis, YAML config. Local first, deploy to GCP Mumbai later.
- IntelliJ must use "Bundled Maven 3" (Settings > Build Tools > Maven), not the Maven wrapper (it imported silently with no dependencies).
- JVM time zone forced to Asia/Kolkata (main() and surefire argLine).
- Keep ONE copy of the project (C:\projects\hospital-queue), outside OneDrive.
- Do not use Spring's stock RedisCache or allEntries eviction (see ARCHITECTURE.md, Cache).

## Stages done (each has tests; all green through Stage 13, Stage 14 delivered and awaiting the user's test results)
1. Common foundation, hospitals and specialties (cached lists), error format, request id filter
2. Doctors; hospital duplicate protection (V4)
3. Sessions (slots): create, list, pause or open, capacity (V5 no overlap)
4. Patients (+91 phone normalised and masked)
5. Token booking core (atomic counter)
6. Slot hold in Redis and checkout (V6)
7. Payment result handling with refunds (stub callback)
8. Doctor queue (V7)
9. Live queue view
10. Field encryption and consultations
11. Immutable encrypted prescriptions (V8)
12. Pharmacy directory; cache fixes (version tokens, SynchronousRedisCache, fail-fast cache errors in tests)
13. Sending prescriptions to a chosen pharmacy (V9)
14. Pharmacy answers, patient accept or decline, preparing, ready, collected

## API summary (all open until authentication)
- Admin: POST /api/admin/hospitals, /api/admin/specialties, /api/admin/hospitals/{hospitalId}/doctors, /api/admin/pharmacies. Reads: GET /api/hospitals, /api/hospitals/{id}, /api/specialties, /api/doctors (?hospitalId, specialtyId), /api/doctors/{id}, /api/pharmacies (?hospitalId), /api/pharmacies/{id}
- Sessions: POST and GET /api/doctors/{doctorId}/slots; PATCH /api/slots/{id}/status and /capacity
- Patients: POST /api/patients, GET /api/patients/{id}; GET /api/patients/{id}/tokens, /prescriptions, /pharmacy-orders
- Booking: POST /api/checkouts, GET /api/checkouts/{id}, POST /api/checkouts/{id}/payment-callback (DEV ONLY); GET /api/tokens/{id}
- Queue: POST /api/queue/tokens/{id}/check-in, /api/queue/slots/{id}/next, /api/queue/tokens/{id}/complete, /no-show; GET /api/slots/{id}/queue and /queue/tokens/{tokenId}
- Consultation: POST /api/consultations, GET /api/consultations/{id}, PUT /api/consultations/{id}/notes
- Prescription: POST and GET /api/consultations/{id}/prescription; GET /api/prescriptions/{id}
- Pharmacy orders: POST /api/pharmacy-orders; GET /api/pharmacy-orders/{id}, /api/pharmacies/{id}/orders (?status, page, size); POST /api/pharmacy-orders/{id}/respond, /accept, /decline, /preparing, /ready, /collected

## Migrations
V1 schema (17 tables) | V2 specialty name case-insensitive | V3 doctor registration case-insensitive | V4 hospital name+address unique | V5 slot no overlap | V6 one open checkout | V7 one consultation per session | V8 prescription item order | V9 pharmacy order patient

## Temporary or dev-only items that MUST change before real use
- SecurityConfig permits everything; patientId in request bodies; /api/admin open
- Payment stub callback (app.payment.stub-enabled) instead of a real gateway with webhook signature check and refunds
- Public dev field-encryption key (set FIELD_ENCRYPTION_KEY); Spring Boot patch version has advisories (update)
- audit_log and app_user exist but are not used yet; no consultation ended_at (wait estimates use a setting); no token cancel; no cleanup of expired PENDING checkouts; no notifications

## Next (in order)
- [ ] 15. Update these docs in the repo (this file set) and commit
- [ ] 16. Authentication and authorization: JWT roles, patient OTP, staff passwords, resource-level rules, audit log writes for health data reads, restrict /api/admin, remove patientId from bodies
- [ ] 17. Real payment gateway (webhook signature, refunds), scheduled cleanup of expired checkouts, token cancel
- [ ] 18. Billing: plans, subscriptions, feature flags; consultation ended_at
- [ ] 19. Notifications (ready alert), UI (React), GCP deployment, Spring Boot patch update, location search for pharmacies and hospitals

## Environment notes for the next model
- Docker Desktop must be running for tests and the app (`docker compose up -d`). If Testcontainers reports "Previous attempts to find a Docker environment failed", Docker is not running; 58 integration tests then error at context start (not real failures).
- Reset the dev database with `docker compose down -v` after changing an already-applied migration.
- Redis keys: `docker exec -it hospital-queue-redis-1 redis-cli keys "hq:*"`.
- Lesson: when something is intermittent, measure (diagnostic tests with numbers) before changing code; swallowed cache errors hide the cause, so tests run with app.cache.fail-fast=true.
