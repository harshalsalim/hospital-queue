package com.hospitalqueue.pharmacy.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for adding a pharmacy to the directory.
 *
 * @param hospitalId owning hospital; required for an in-house pharmacy, leave out for an independent pharmacy
 * @param name       pharmacy name, 1 to 255 characters
 * @param inHouse    true for a hospital's own pharmacy (then {@code hospitalId} is required); omitted counts as false
 */
public record CreatePharmacyRequest(
        UUID hospitalId,

        @NotBlank(message = "name is required")
        @Size(max = 255, message = "name must be at most 255 characters")
        String name,

        Boolean inHouse) {
}
