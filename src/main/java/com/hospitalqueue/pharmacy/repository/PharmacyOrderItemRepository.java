package com.hospitalqueue.pharmacy.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.hospitalqueue.pharmacy.entity.PharmacyOrderItem;

/**
 * Data access for the medicine lines of pharmacy orders. Lines of many orders are loaded with ONE query, never one query
 * per order, which avoids the N+1 query problem.
 */
public interface PharmacyOrderItemRepository extends JpaRepository<PharmacyOrderItem, UUID> {

    /** All lines of the given orders, in no particular order. */
    List<PharmacyOrderItem> findByPharmacyOrderIdIn(Collection<UUID> pharmacyOrderIds);

    /**
     * Records how many units the pharmacy can supply for one line. The database refuses a quantity below 0 or above the
     * requested one.
     *
     * @return 1 when the line was updated, 0 when no such line exists in that order
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE pharmacy_order_item SET quantity_available = :quantity, updated_at = now() "
            + "WHERE id = :id AND pharmacy_order_id = :orderId", nativeQuery = true)
    int setAvailable(@Param("id") UUID id, @Param("orderId") UUID orderId, @Param("quantity") int quantity);
}
