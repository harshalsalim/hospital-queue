package com.hospitalqueue.pharmacy.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/**
 * Request body for an action only the order's patient may take (accepting a partial order, or declining an order).
 *
 * @param patientId the patient acting; it must be the order's patient. In the authentication stage this comes from the
 *                  login instead.
 */
public record PatientActionRequest(
        @NotNull(message = "patientId is required")
        UUID patientId) {
}
