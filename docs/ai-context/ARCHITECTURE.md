# Architecture

## Style
Modular monolith: ONE deployable Spring Boot app, several strictly separated modules (packages under com.hospitalqueue). Split a module into its own service later only when it needs separate scaling.

## Modules, tables and dependencies
| Module | Responsibility | Owns tables |
|---|---|---|
| admin | hospitals, specialties | hospital, specialty |
| doctor | doctors, sessions (slots) | doctor, slot |
| patient | patients, token booking, checkout and payment, doctor queue, live queue view | patient, token |
| billing | convenience-fee ledger (later: plans, subscriptions, feature flags) | fee_ledger (later: plan, subscription) |
| consultation | consultations, prescriptions | consultation, prescription, prescription_item |
| pharmacy | directory, orders, fulfilment | pharmacy, pharmacy_order, pharmacy_order_item |
| common | errors, config, caching, encryption, security | audit_log (planned use), app_user (planned use) |

Dependency direction (no cycles): patient -> doctor, admin, billing; consultation -> patient, doctor; pharmacy -> consultation, patient, admin. Queue code lives in the patient module to avoid a doctor -> patient cycle.

## Recurring patterns
- Atomic conditional UPDATE for every status change and counter (token booking counter with RETURNING, queue steps, order steps); two actors can never both succeed.
- Partial unique / unique / exclusion indexes are the real guarantee: one open checkout per patient and slot (V6), one consultation per token (V1/V7), no overlapping sessions (V5, btree_gist), one IN_CONSULTATION token per session (V7), one prescription per consultation (V1), one non-REJECTED pharmacy order per prescription (V1).
- Create-with-children runs in a TransactionTemplate; a DataIntegrityViolationException after rollback is resolved by re-querying the winner (idempotent retry) or a 409.
- Lists are paged (max 100) and load child rows with ONE query (findBy...In), never N+1.
- Cache: SynchronousRedisCache (every put/evict/clear visible at once; the stock RedisCache was measured not read-your-writes consistent: 117/300 puts unreadable). Writes inside a transaction apply after commit. List invalidation uses version tokens (CacheVersions, family names in CacheNames). TTLs: default 10 min, specialties 1 h, live queue 3 s, version tokens 24 h. If Redis fails, errors are logged and reads fall through to the database (tests fail fast instead).
- Field encryption: AES-256-GCM, values stored as `v1:` + ciphertext, key from app.security.field-encryption-key (env FIELD_ENCRYPTION_KEY).

## Redis usage
- hq:<cache>::<key> cache entries (hospitals, specialties, doctors, queue snapshot `slot:<slotId>` 3 s, pharmacies, cache-versions)
- hq:hold:{slotId} slot holds: ZSET + Lua, 900 s; fails closed with 503 HOLD_UNAVAILABLE when Redis is down

## Flows
### Token booking
1. Patient discovers doctors (by hospital, specialty) and sessions (slots: date, time window, capacity 1 to 500, no overlaps, max 90 days ahead).
2. POST /api/checkouts: Redis hold (15 min) + a PENDING fee_ledger row (fee 1000 paise = Rs 10, convenience-fee-paise). Idempotent (201 new, 200 existing).
3. Payment result (POST /api/checkouts/{id}/payment-callback, stub, enabled only with app.payment.stub-enabled=true, DEV ONLY): SUCCESS links a token (unique token_id) after an atomic booked_count increment; FAILED, a full or paused or ended slot, or a duplicate payment are recorded as REFUNDED. A real gateway with signed webhooks replaces the stub.
### Doctor queue and live view
- Token statuses: BOOKED, WAITING (checked in), IN_CONSULTATION, COMPLETED, NO_SHOW. Endpoints under /api/queue: check-in, next (FOR UPDATE SKIP LOCKED, one IN_CONSULTATION per session), complete, no-show.
- GET /api/slots/{id}/queue and /queue/tokens/{tokenId}: counts, tokensAhead and an estimate (ahead x average-consultation-minutes, default 10), cached 3 s and evicted on every queue change.
### Consultation and prescription
- Consultation can be started only for an IN_CONSULTATION token (retry-safe, one per token); doctor, hospital and patient come from the token's session. Notes are encrypted.
- A prescription (advice, lab tests, up to 20 medicines with name, dosage, days, quantity, doctor's order kept via sort_order) is issued once per consultation and is immutable; the doctor's council registration is copied onto it.
### Pharmacy
- Directory: independent pharmacies (no hospital) or a hospital's in-house pharmacy. A patient may choose an independent pharmacy or the prescribing hospital's own.
- POST /api/pharmacy-orders (the patient's consent): own prescription only, with medicines, one open order per prescription, safe to repeat for the same pharmacy.
- Order states: SENT -> ACCEPTED | PARTIAL | REJECTED (pharmacy answers with a quantity per line in ONE transaction); PARTIAL -> ACCEPTED (patient accepts) ; SENT/PARTIAL/ACCEPTED -> REJECTED (patient declines); ACCEPTED -> PREPARING -> READY -> COLLECTED (pharmacy). Repeating a step is a no-op; a wrong-state step is 409 INVALID_ORDER_STATE. REJECTED frees the prescription for another pharmacy.

## Security (current state and plan)
- CURRENT: SecurityConfig permits everything (DEV ONLY). Several requests carry a patientId in the body (checkout, pharmacy order, accept/decline) only because there is no login yet.
- PLANNED (next stage): JWT access tokens with roles from app_user; patients log in by phone OTP (stubbed in dev), staff by email and password (BCrypt); resource-level rules (doctor: own consultations and prescriptions; pharmacy staff: orders sent to their pharmacy; patient: own data; hospital admin: own hospital); /api/admin restricted; audit_log row for every read of health data; remove patientId from bodies; OTP rate limiting.
- Always: TLS, database not public, encryption at rest, no PHI in logs.

## Revenue hooks (design now, build later)
fee_ledger row per booked token (convenience fee); plan and subscription tables with per-hospital feature flags; flat monthly pharmacy subscription.

## Deferred
Kafka, Kubernetes, microservices, real-time pharmacy stock sync, teleconsultation, lab booking, ABDM integration, notifications (ready alert), UI.
