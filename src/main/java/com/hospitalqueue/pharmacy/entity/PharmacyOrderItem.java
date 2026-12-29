package com.hospitalqueue.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * One medicine line of a pharmacy order. Maps to table {@code pharmacy_order_item}.
 *
 * <p>It stores no medicine text of its own: it points to the prescription's medicine line, which holds the (encrypted)
 * name and dosage, and records how many units were requested and, once the pharmacy answers, how many it can supply
 * ({@code quantityAvailable}, null until then). Immutable like the order; the answer is written by an atomic update.
 */
@Entity
@Table(name = "pharmacy_order_item")
public class PharmacyOrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "pharmacy_order_id", nullable = false, updatable = false)
    private UUID pharmacyOrderId;

    @Column(name = "prescription_item_id", nullable = false, updatable = false)
    private UUID prescriptionItemId;

    @Column(name = "quantity_requested", nullable = false, updatable = false)
    private int quantityRequested;

    @Column(name = "quantity_available", updatable = false)
    private Integer quantityAvailable;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, updatable = false)
    private Instant updatedAt;

    /** Required by JPA; not for application use. */
    protected PharmacyOrderItem() {
    }

    public PharmacyOrderItem(UUID pharmacyOrderId, UUID prescriptionItemId, int quantityRequested) {
        this.pharmacyOrderId = pharmacyOrderId;
        this.prescriptionItemId = prescriptionItemId;
        this.quantityRequested = quantityRequested;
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

    public UUID getPharmacyOrderId() {
        return pharmacyOrderId;
    }

    public UUID getPrescriptionItemId() {
        return prescriptionItemId;
    }

    public int getQuantityRequested() {
        return quantityRequested;
    }

    public Integer getQuantityAvailable() {
        return quantityAvailable;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
