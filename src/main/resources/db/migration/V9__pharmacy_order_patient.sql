-- A pharmacy order records which patient it belongs to, so a patient's orders can be listed directly and ownership can be
-- checked without going through the prescription. (No orders exist yet, so the NOT NULL column can be added safely.)
ALTER TABLE pharmacy_order
    ADD COLUMN patient_id UUID NOT NULL REFERENCES patient (id);

CREATE INDEX idx_pharmacy_order_patient_id ON pharmacy_order (patient_id, created_at DESC);
