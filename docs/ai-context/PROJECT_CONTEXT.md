# Project context (paste this FIRST into any AI model)
(Last updated after Stage 14. Read ARCHITECTURE.md and PROGRESS.md next.)

## What we are building
HospitalQueue (working name): a real-time token and queue management system for hospitals in Kerala, with prescriptions and pharmacy fulfilment.
- Patients book a token for a doctor session, pay a small convenience fee, and track the live queue.
- Doctors run the queue (check-in, next, complete, no-show), record the consultation and issue a prescription.
- Patients see their prescription, choose a pharmacy, and track the order until they collect the medicines.
- Pharmacies answer orders per medicine (accepted, partial, rejected) and prepare them.
- Hospital admins manage doctors, subscriptions and analytics (later).

## Roles
PATIENT, DOCTOR, PHARMACY_STAFF, HOSPITAL_ADMIN, SYSTEM_ADMIN (the `app_user.role` check constraint; authentication is not built yet).

## Who you are working with
- A Kerala-based developer who is new to application development but knows Java and SQL. Uses IntelliJ IDEA, the Bruno API client, Docker Desktop and a private GitHub repo.
- The AI writes ALL the code. Always give COMPLETE files (never partial edits), in stages of roughly 10 to 15 files that the user pastes into IntelliJ, then runs the tests, starts the app and checks APIs in Bruno before the next stage.
- Every stage ends with a numbered "Step N": files to add or replace (listed by package), the Maven test goal to run (Docker must be running), Bruno checks, DB or Redis checks with docker exec commands, and a commit message. One step = one complete task; no micro-steps, no talking down.
- The AI cannot compile or run the code and must say so. The user pastes failing test names and error text; fix by sending the corrected FULL file.
- If a diagnosis is uncertain, say so and add a diagnostic test rather than guessing repeatedly.

## Tech stack (do not change without asking)
- Java 21, Spring Boot 4.1.2 (Spring Framework 7, Spring Security 7, Hibernate 7, Jackson 3), Maven, YAML configuration
- PostgreSQL 16 + Flyway migrations; Redis 7; Docker Compose for local development (containers hospital-queue-postgres-1 and hospital-queue-redis-1)
- Tests: JUnit 5, Mockito, Spring MockMvc (standalone), Testcontainers (real PostgreSQL and Redis; Docker Desktop must be running)
- NOT in the MVP: Kafka, Kubernetes, microservice split. Deployment target later: GCP Mumbai region (Cloud SQL, Cloud Run).

## Repo layout
ONE Maven project. Each business module is a package under com.hospitalqueue with sub-packages controller, service, repository, entity, dto.
- admin (hospital, specialty), doctor (doctors and slots/sessions), patient (patients, token booking, checkout, queue, live queue status), billing (fee ledger: FeeLedger, FeeStatus, FeeLedgerService), consultation (consultations, prescriptions), pharmacy (directory, orders, fulfilment), common (config, security, exceptions, dto)
- common/config: CacheConfig, SynchronousRedisCache(+Manager), CacheVersions, CacheNames, CacheErrorConfig, ClockConfig; common/security: FieldEncryptor, EncryptedStringConverter, SecurityConfig (permit-all, DEV ONLY); common/exception: ApiException, ApiError, GlobalExceptionHandler; common/dto: PageResponse
- src/main/resources/application.yaml, db/migration (V1 to V9), src/test/resources/config/application.yaml (test-only overrides)
- docs/ai-context: these files

## Coding rules
1. Layers: controller -> service -> repository. Controllers never touch repositories. Never return entities from APIs; use Java records as DTOs. Validate input with jakarta.validation.
2. One JSON error format ApiError {code, message, timestamp, requestId, details}. Throw ApiException (notFound, badRequest, conflict, or new ApiException(HttpStatus, code, message)).
3. A module never reads another module's tables; it calls that module's public service. Cross-module references are plain UUIDs, not JPA relationships. Dependency direction: patient -> doctor and billing; consultation -> patient and doctor; pharmacy -> consultation, patient and admin.
4. IDs are UUID, timestamps are Instant (UTC); the business clock is Asia/Kolkata (ClockConfig). The JVM default time zone is set to Asia/Kolkata in main() and the surefire argLine; do not remove it.
5. Every schema change is a NEW Flyway file (two underscores after the version). Never edit an applied migration. If a new migration is numbered below an applied one, reset the dev DB with `docker compose down -v`.
6. Status changes and counters use ONE atomic conditional UPDATE ("only if still in this state") returning the row count, never read-modify-write. Entities are mostly immutable (updatable = false).
7. The database is the real guarantee: unique, partial unique and exclusion indexes, check constraints; the service adds a friendly pre-check and maps a DataIntegrityViolationException to the right 409 (re-query the winner; if there is none, rethrow).
8. Multi-row writes run in a TransactionTemplate so a failure rolls everything back and the race handler can catch the violation outside the transaction.
9. Caching: Redis via SynchronousRedisCache only. Cache DTO records (Serializable), never entities, never health data. NEVER use @CacheEvict(allEntries = true) or Cache.clear(): lists carry a version token in their key (`'v' + @cacheVersions.of('<family>') + ...`) and writes evict the single version entry (`@CacheEvict(cacheNames = CacheNames.VERSIONS, key = "'<family>'")`). Single-record entries are kept because records are immutable.
10. Health data (consultation notes, therapy advice, lab tests, medicine names and dosages) is encrypted at rest with @Convert(converter = EncryptedStringConverter.class). Never log it, never put it in error messages, never cache it, never put it in list responses (lists show counts and ids).
11. No secrets in code. The dev field-encryption key in application.yaml is public and for development only; real deployments must set FIELD_ENCRYPTION_KEY.
12. Use only Spring Boot 4 / Spring Framework 7 APIs. If unsure whether a class or property exists, say so.
13. Javadoc on every class and public method.

## Test conventions
- Per stage: Mockito unit tests for services (fake repositories, real TransactionTemplate on a mocked PlatformTransactionManager), standalone MockMvc tests for controllers with GlobalExceptionHandler, Spring-context cache tests with ConcurrentMapCacheManager (include the VERSIONS cache and a CacheVersions bean), and real-database integration tests in package com.hospitalqueue (use @SpringBootTest and @Import(TestcontainersConfiguration.class)), including races with several threads and a CountDownLatch.
- Mockito pitfall: never re-stub a method that currently throws with when(mock.x()); use one test per case or doReturn(...).when(mock).x().
- Test configuration (src/test/resources/config/application.yaml) turns on app.cache.fail-fast so a cache error fails a test loudly, and uses patient Redis timeouts.

## Privacy rules
- Development uses FAKE data only. Never paste real patient data into any AI tool.
- The patient chooses the pharmacy (consent); only that pharmacy sees the prescription's medicines, plus the doctor's registration, never therapy advice or lab tests.
- Every read of health data will be written to audit_log once authentication exists.
- Relevant law: DPDP Act 2023 and ABDM guidelines (DISHA never became law). Pharmacy revenue is a flat subscription, not a per-prescription commission. No medicine sales in the MVP.

## Rules for the AI assistant
- One stage at a time, complete files, no invented libraries or versions.
- Update docs/ai-context/PROGRESS.md at the end of every stage.
