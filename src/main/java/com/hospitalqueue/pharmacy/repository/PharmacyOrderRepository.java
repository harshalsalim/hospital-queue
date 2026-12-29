package com.hospitalqueue.pharmacy.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.hospitalqueue.pharmacy.entity.OrderStatus;
import com.hospitalqueue.pharmacy.entity.PharmacyOrder;

/**
 * Data access for pharmacy orders. The database guarantees one order per prescription that is not REJECTED (partial unique
 * index), and the lookups below use the indexes on patient_id and (pharmacy_id, status).
 *
 * <p>Status changes are single conditional UPDATE statements ("only if the order is still in this state"), so two people acting
 * on the same order cannot both succeed and no step can be applied out of order. Each returns the number of rows changed:
 * 1 = this call did it, 0 = the order does not exist or is not in a state that allows the change.
 */
public interface PharmacyOrderRepository extends JpaRepository<PharmacyOrder, UUID> {

    /** The prescription's current order: the one whose status is not the given one (pass REJECTED), if any. */
    Optional<PharmacyOrder> findFirstByPrescriptionIdAndStatusNot(UUID prescriptionId, OrderStatus status);

    /** The patient's 50 most recent orders, newest first. */
    List<PharmacyOrder> findTop50ByPatientIdOrderByCreatedAtDesc(UUID patientId);

    /** A pharmacy's orders, one page at a time. */
    Page<PharmacyOrder> findByPharmacyId(UUID pharmacyId, Pageable pageable);

    /** A pharmacy's orders with one status, one page at a time. */
    Page<PharmacyOrder> findByPharmacyIdAndStatus(UUID pharmacyId, OrderStatus status, Pageable pageable);

    /** SENT to the pharmacy's answer: ACCEPTED, PARTIAL or REJECTED. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE pharmacy_order SET status = :newStatus, updated_at = now() "
            + "WHERE id = :id AND status = 'SENT'", nativeQuery = true)
    int answer(@Param("id") UUID id, @Param("newStatus") String newStatus);

    /** Moves an order from one status to the next one, only if it is currently in the first. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE pharmacy_order SET status = :toStatus, updated_at = now() "
            + "WHERE id = :id AND status = :fromStatus", nativeQuery = true)
    int move(@Param("id") UUID id, @Param("fromStatus") String fromStatus, @Param("toStatus") String toStatus);

    /** SENT, PARTIAL or ACCEPTED to REJECTED: the patient declines before the pharmacy starts preparing. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE pharmacy_order SET status = 'REJECTED', updated_at = now() "
            + "WHERE id = :id AND status IN ('SENT', 'PARTIAL', 'ACCEPTED')", nativeQuery = true)
    int decline(@Param("id") UUID id);
}
