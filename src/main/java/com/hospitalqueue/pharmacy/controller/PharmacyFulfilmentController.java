package com.hospitalqueue.pharmacy.controller;

import java.util.UUID;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.hospitalqueue.pharmacy.dto.PatientActionRequest;
import com.hospitalqueue.pharmacy.dto.PharmacyOrderResponse;
import com.hospitalqueue.pharmacy.dto.RespondToOrderRequest;
import com.hospitalqueue.pharmacy.service.PharmacyFulfilmentService;

import jakarta.validation.Valid;

/**
 * Endpoints for what happens to an order after it was sent. TEMPORARY: open until the authentication stage, when
 * {@code respond}, {@code preparing}, {@code ready} and {@code collected} will be allowed only for staff of the order's
 * pharmacy, and {@code accept} and {@code decline} only for the order's patient (taken from the login).
 *
 * <p>Every endpoint returns the order after the step (200). Repeating a step the order already went through returns it
 * unchanged; a step that does not fit the order's state returns 409 {@code INVALID_ORDER_STATE}; an unknown order returns 404.
 */
@RestController
@RequestMapping("/api/pharmacy-orders")
public class PharmacyFulfilmentController {

    private final PharmacyFulfilmentService fulfilmentService;

    public PharmacyFulfilmentController(PharmacyFulfilmentService fulfilmentService) {
        this.fulfilmentService = fulfilmentService;
    }

    /**
     * The pharmacy answers a SENT order with one quantity per medicine line. The order becomes ACCEPTED, PARTIAL or REJECTED.
     * 400 for an incomplete or invalid answer; 409 {@code ORDER_ALREADY_ANSWERED} when it was answered before.
     */
    @PostMapping("/{id}/respond")
    public PharmacyOrderResponse respond(@PathVariable UUID id, @Valid @RequestBody RespondToOrderRequest request) {
        return fulfilmentService.respond(id, request.items());
    }

    /** The patient accepts a PARTIAL order so it can be prepared. 403 for another patient's order. */
    @PostMapping("/{id}/accept")
    public PharmacyOrderResponse accept(@PathVariable UUID id, @Valid @RequestBody PatientActionRequest request) {
        return fulfilmentService.acceptPartial(id, request.patientId());
    }

    /** The patient declines an order before preparation starts, so the prescription can go to another pharmacy. 403 for another patient's order. */
    @PostMapping("/{id}/decline")
    public PharmacyOrderResponse decline(@PathVariable UUID id, @Valid @RequestBody PatientActionRequest request) {
        return fulfilmentService.decline(id, request.patientId());
    }

    /** The pharmacy starts preparing an ACCEPTED order. */
    @PostMapping("/{id}/preparing")
    public PharmacyOrderResponse preparing(@PathVariable UUID id) {
        return fulfilmentService.startPreparing(id);
    }

    /** The pharmacy marks a PREPARING order as ready to collect. */
    @PostMapping("/{id}/ready")
    public PharmacyOrderResponse ready(@PathVariable UUID id) {
        return fulfilmentService.markReady(id);
    }

    /** The pharmacy marks a READY order as collected by the patient. */
    @PostMapping("/{id}/collected")
    public PharmacyOrderResponse collected(@PathVariable UUID id) {
        return fulfilmentService.markCollected(id);
    }
}
