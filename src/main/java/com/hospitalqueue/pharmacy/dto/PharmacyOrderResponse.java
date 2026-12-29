package com.hospitalqueue.pharmacy.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.hospitalqueue.pharmacy.entity.OrderStatus;

/**
 * A pharmacy order with its medicines, for the patient and for the pharmacy the patient chose. Health information: never
 * log it. It carries only what is needed to fulfil the order: the medicines, quantities and the prescribing doctor's
 * registration (so the pharmacy can verify the prescription). It deliberately leaves out the doctor's therapy advice and
 * lab tests.
 *
 * @param id                        order id
 * @param hospitalId                hospital where the prescription was issued
 * @param patientId                 the patient
 * @param prescriptionId            the prescription
 * @param pharmacyId                the pharmacy the patient chose
 * @param status                    where the order stands
 * @param chosenAt                  when the patient chose this pharmacy (UTC)
 * @param doctorRegistrationCouncil council of the prescribing doctor
 * @param doctorRegistrationNumber  registration number of the prescribing doctor
 * @param prescribedAt              when the prescription was issued (UTC)
 * @param items                     the medicines, in the order the doctor wrote them
 */
public record PharmacyOrderResponse(
        UUID id,
        UUID hospitalId,
        UUID patientId,
        UUID prescriptionId,
        UUID pharmacyId,
        OrderStatus status,
        Instant chosenAt,
        String doctorRegistrationCouncil,
        String doctorRegistrationNumber,
        Instant prescribedAt,
        List<OrderItem> items) {

    /**
     * One medicine line of the order.
     *
     * @param id                 order line id
     * @param prescriptionItemId the prescription's medicine line this refers to
     * @param medicineName       medicine name
     * @param dosage             how to take it
     * @param durationDays       how many days
     * @param quantityRequested  units the patient needs
     * @param quantityAvailable  units the pharmacy can supply, null until the pharmacy answers
     */
    public record OrderItem(
            UUID id,
            UUID prescriptionItemId,
            String medicineName,
            String dosage,
            int durationDays,
            int quantityRequested,
            Integer quantityAvailable) {
    }
}
