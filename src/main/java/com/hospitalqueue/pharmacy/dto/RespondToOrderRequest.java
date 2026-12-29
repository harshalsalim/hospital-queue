package com.hospitalqueue.pharmacy.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/**
 * Request body with the pharmacy's answer to an order: one entry for EVERY medicine line of the order. The order becomes
 * ACCEPTED when every medicine is fully available, REJECTED when none is available at all, and PARTIAL otherwise.
 *
 * @param items the answers, one per medicine line, up to 50
 */
public record RespondToOrderRequest(
        @Valid
        @NotEmpty(message = "items are required")
        @Size(max = 50, message = "an answer can have at most 50 items")
        List<ItemAnswerRequest> items) {
}
