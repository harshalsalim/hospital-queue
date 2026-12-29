package com.hospitalqueue.pharmacy.dto;

import java.time.Instant;
import java.util.UUID;

import com.hospitalqueue.pharmacy.entity.OrderStatus;

/**
 * An order in a list. It carries no medicine names (data minimization): open the order to see the medicines.
 *
 * @param id             order id
 * @param prescriptionId the prescription
 * @param pharmacyId     the pharmacy
 * @param status         where the order stands
 * @param itemCount      number of medicine lines
 * @param chosenAt       when the patient chose this pharmacy (UTC)
 */
public record PharmacyOrderSummaryResponse(
        UUID id,
        UUID prescriptionId,
        UUID pharmacyId,
        OrderStatus status,
        int itemCount,
        Instant chosenAt) {
}
