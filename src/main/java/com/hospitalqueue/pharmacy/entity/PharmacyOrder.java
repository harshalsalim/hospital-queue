package com.hospitalqueue.pharmacy.entity;

import java.time.Instant;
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
 * A patient's prescription sent to one pharmacy. Maps to table {@code pharmacy_order}.
 *
 * <p>Sending is the patient's consent for exactly this pharmacy to see the prescription, and {@code chosenAt} records
 * when. The database allows only one order per prescription that is not REJECTED, so a prescription is with one pharmacy at
 * a time. Every column is {@code updatable = false}: the status changes only through atomic conditional updates (added in the
 * pharmacy-staff stage), never by saving a stale copy of the entity. All ids are plain ids, not JPA relationships.
 */
@Entity
@Table(name = "pharmacy_order")
public class PharmacyOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "hospital_id", nullable = false, updatable = false)
    private UUID hospitalId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "prescription_id", nullable = false, updatable = false)
    private UUID prescriptionId;

    @Column(name = "pharmacy_id", nullable = false, updatable = false)
    private UUID pharmacyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, updatable = false, length = 20)
    private OrderStatus status;

    @Column(name = "chosen_at", nullable = false, updatable = false)
    private Instant chosenAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, updatable = false)
    private Instant updatedAt;

    /** Required by JPA; not for application use. */
    protected PharmacyOrder() {
    }

    /** Creates a new order in status SENT. */
    public PharmacyOrder(UUID hospitalId, UUID patientId, UUID prescriptionId, UUID pharmacyId) {
        this.hospitalId = hospitalId;
        this.patientId = patientId;
        this.prescriptionId = prescriptionId;
        this.pharmacyId = pharmacyId;
        this.status = OrderStatus.SENT;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.chosenAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getHospitalId() {
        return hospitalId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getPrescriptionId() {
        return prescriptionId;
    }

    public UUID getPharmacyId() {
        return pharmacyId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public Instant getChosenAt() {
        return chosenAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
