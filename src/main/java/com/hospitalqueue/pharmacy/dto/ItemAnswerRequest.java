package com.hospitalqueue.pharmacy.dto;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * The pharmacy's answer for one medicine line.
 *
 * @param orderItemId       the line of the order (from the order's {@code items[].id})
 * @param quantityAvailable units the pharmacy can supply: 0 if none, at most the quantity requested
 */
public record ItemAnswerRequest(
        @NotNull(message = "orderItemId is required")
        UUID orderItemId,

        @NotNull(message = "quantityAvailable is required")
        @Min(value = 0, message = "quantityAvailable cannot be negative")
        @Max(value = 1000, message = "quantityAvailable must be at most 1000")
        Integer quantityAvailable) {
}
