package com.hospitalqueue.pharmacy.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/**
 * Request body for sending a prescription to a pharmacy.
 *
 * @param patientId      the patient sending it; it must be the patient the prescription belongs to. In the authentication
 *                       stage this comes from the login instead.
 * @param prescriptionId the prescription to send
 * @param pharmacyId     the pharmacy the patient chose; only this pharmacy will see the prescription
 */
public record CreatePharmacyOrderRequest(
        @NotNull(message = "patientId is required")
        UUID patientId,

        @NotNull(message = "prescriptionId is required")
        UUID prescriptionId,

        @NotNull(message = "pharmacyId is required")
        UUID pharmacyId) {
}
