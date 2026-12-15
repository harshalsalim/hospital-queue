package com.hospitalqueue.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/**
 * A pharmacy that can fulfil prescriptions. Maps to table {@code pharmacy}.
 *
 * <p>Two kinds exist. An <b>in-house</b> pharmacy belongs to a hospital (the database requires a hospital for it) and
 * serves that hospital's patients. An <b>independent</b> pharmacy has no hospital and can serve patients of any hospital.
 * The hospital is a plain id, not a JPA relationship, to keep module boundaries clean.
 */
@Entity
@Table(name = "pharmacy")
public class Pharmacy {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "hospital_id", updatable = false)
    private UUID hospitalId;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Column(name = "is_in_house", nullable = false, updatable = false)
    private boolean inHouse;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA; not for application use. */
    protected Pharmacy() {
    }

    /**
     * @param hospitalId owning hospital for an in-house pharmacy, otherwise null
     * @param name       pharmacy name
     * @param inHouse    true for a hospital's own pharmacy
     */
    public Pharmacy(UUID hospitalId, String name, boolean inHouse) {
        this.hospitalId = hospitalId;
        this.name = name;
        this.inHouse = inHouse;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getHospitalId() {
        return hospitalId;
    }

    public String getName() {
        return name;
    }

    public boolean isInHouse() {
        return inHouse;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
