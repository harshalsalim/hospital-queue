-- Authentication foundation.
--
-- 1. A doctor's login account points to the doctor record, so "this doctor's own consultations" can be decided from the
--    login alone.
-- 2. Sign-in attempts are counted per account; after too many failures the account is locked for a while.
-- 3. The role/link rule is rebuilt to include doctor_id: a DOCTOR needs a hospital AND a doctor; every other role has none.
-- (No accounts exist yet, so the new rule can be applied safely.)
ALTER TABLE app_user
    ADD COLUMN doctor_id UUID UNIQUE REFERENCES doctor (id),
    ADD COLUMN failed_login_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN locked_until TIMESTAMPTZ;

ALTER TABLE app_user DROP CONSTRAINT ck_app_user_role_links;

ALTER TABLE app_user ADD CONSTRAINT ck_app_user_role_links CHECK (
    (role = 'SYSTEM_ADMIN'   AND hospital_id IS NULL     AND pharmacy_id IS NULL     AND patient_id IS NULL     AND doctor_id IS NULL) OR
    (role = 'HOSPITAL_ADMIN' AND hospital_id IS NOT NULL AND pharmacy_id IS NULL     AND patient_id IS NULL     AND doctor_id IS NULL) OR
    (role = 'DOCTOR'         AND hospital_id IS NOT NULL AND pharmacy_id IS NULL     AND patient_id IS NULL     AND doctor_id IS NOT NULL) OR
    (role = 'PATIENT'        AND hospital_id IS NULL     AND pharmacy_id IS NULL     AND patient_id IS NOT NULL AND doctor_id IS NULL) OR
    (role = 'PHARMACY_STAFF' AND hospital_id IS NULL     AND pharmacy_id IS NOT NULL AND patient_id IS NULL     AND doctor_id IS NULL)
);

ALTER TABLE app_user ADD CONSTRAINT ck_app_user_failed_logins CHECK (failed_login_count >= 0);
