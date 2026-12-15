package com.hospitalqueue.pharmacy.repository;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.hospitalqueue.pharmacy.entity.Pharmacy;

/** Data access for pharmacies. The hospital filter uses the index on hospital_id created in V1. */
public interface PharmacyRepository extends JpaRepository<Pharmacy, UUID> {

    /** Independent pharmacies only (those that belong to no hospital). */
    Page<Pharmacy> findByHospitalIdIsNull(Pageable pageable);

    /** Independent pharmacies plus the given hospital's own pharmacies. */
    Page<Pharmacy> findByHospitalIdIsNullOrHospitalId(UUID hospitalId, Pageable pageable);
}
