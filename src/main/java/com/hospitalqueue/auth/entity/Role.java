package com.hospitalqueue.auth.entity;

/** The kinds of login account. Matches the check constraint on app_user.role. */
public enum Role {

    /** Runs the whole platform: hospitals, pharmacies, accounts. Linked to nothing. */
    SYSTEM_ADMIN,

    /** Runs one hospital. Linked to a hospital. */
    HOSPITAL_ADMIN,

    /** A doctor. Linked to a hospital and to the doctor record. */
    DOCTOR,

    /** A patient, who signs in with a phone code (no password). Linked to the patient record. */
    PATIENT,

    /** A member of a pharmacy's staff. Linked to a pharmacy. */
    PHARMACY_STAFF
}
