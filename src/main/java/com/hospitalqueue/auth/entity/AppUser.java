package com.hospitalqueue.auth.entity;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * A login account. Maps to table {@code app_user}.
 *
 * <p>Every role has its own links (checked by the database): a doctor has a hospital and a doctor record, a patient has a
 * patient record, pharmacy staff have a pharmacy, and so on. Staff sign in with an email and a password (only the BCrypt hash
 * is stored); patients have neither and sign in with a phone code. The sign-in failure counter and the lock time change only
 * through atomic updates in {@code AppUserRepository}, never by saving this entity, so every column here is
 * {@code updatable = false}. Emails are stored in lower case.
 */
@Entity
@Table(name = "app_user")
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "hospital_id", updatable = false)
    private UUID hospitalId;

    @Column(name = "pharmacy_id", updatable = false)
    private UUID pharmacyId;

    @Column(name = "patient_id", updatable = false)
    private UUID patientId;

    @Column(name = "doctor_id", updatable = false)
    private UUID doctorId;

    @Column(name = "email", updatable = false, length = 255)
    private String email;

    @Column(name = "password_hash", updatable = false, length = 255)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, updatable = false, length = 32)
    private Role role;

    @Column(name = "failed_login_count", nullable = false, updatable = false)
    private int failedLoginCount;

    @Column(name = "locked_until", updatable = false)
    private Instant lockedUntil;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, updatable = false)
    private Instant updatedAt;

    /** Required by JPA; not for application use. */
    protected AppUser() {
    }

    /**
     * @param role         the kind of account
     * @param email        login email (any case; stored in lower case), or null for a patient
     * @param passwordHash BCrypt hash of the password, or null for a patient
     * @param hospitalId   hospital, for HOSPITAL_ADMIN and DOCTOR
     * @param pharmacyId   pharmacy, for PHARMACY_STAFF
     * @param patientId    patient record, for PATIENT
     * @param doctorId     doctor record, for DOCTOR
     */
    public AppUser(Role role, String email, String passwordHash, UUID hospitalId, UUID pharmacyId, UUID patientId,
                   UUID doctorId) {
        this.role = role;
        this.email = email == null ? null : normalizeEmail(email);
        this.passwordHash = passwordHash;
        this.hospitalId = hospitalId;
        this.pharmacyId = pharmacyId;
        this.patientId = patientId;
        this.doctorId = doctorId;
    }

    /** The form in which emails are stored and looked up: trimmed and lower case. */
    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getHospitalId() {
        return hospitalId;
    }

    public UUID getPharmacyId() {
        return pharmacyId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getDoctorId() {
        return doctorId;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Role getRole() {
        return role;
    }

    public int getFailedLoginCount() {
        return failedLoginCount;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
